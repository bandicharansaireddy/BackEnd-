package com.freshmart.api.catalog;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(CatalogController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import({com.freshmart.api.config.SecurityConfig.class, CatalogService.class})
class CatalogControllerTest {
    @Autowired private MockMvc mvc;
    @MockitoBean private ProductRepository products;
    @MockitoBean private CategoryRepository categories;
    @MockitoBean private ProductImageRepository images;
    @MockitoBean private com.freshmart.api.user.UserRepository users;
    @MockitoBean private com.freshmart.api.auth.JwtAuthenticationFilter jwtFilter;

    @Test
    void searchPassesValidatedFiltersToRepository() throws Exception {
        when(products.search(eq("fruit"), isNull(), eq("mango"), eq(new BigDecimal("20.00")),
            eq(new BigDecimal("200.00")), any(Pageable.class))).thenReturn(Page.empty());

        mvc.perform(get("/api/public/products")
                .param("q", "mango")
                .param("category", "fruit")
                .param("minPrice", "20.00")
                .param("maxPrice", "200.00")
                .param("page", "0")
                .param("size", "12")
                .param("sort", "price-asc"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.content").isArray())
            .andExpect(jsonPath("$.totalElements").value(0));

        verify(products).search(eq("fruit"), isNull(), eq("mango"), eq(new BigDecimal("20.00")),
            eq(new BigDecimal("200.00")), any(Pageable.class));
    }

    @Test
    void rejectsInvalidPriceRange() throws Exception {
        mvc.perform(get("/api/public/products").param("minPrice", "300").param("maxPrice", "10"))
            .andExpect(status().isBadRequest());
        verifyNoInteractions(products);
    }

    @Test
    void rejectsUnboundedPageSizes() throws Exception {
        mvc.perform(get("/api/public/products").param("size", "101"))
            .andExpect(status().isBadRequest());
        verifyNoInteractions(products);
    }

    @Test
    void passesCategoryNameToDatabaseAndLoadsImagesInOneBatch() throws Exception {
        var first = mock(Product.class);
        var second = mock(Product.class);
        when(first.getId()).thenReturn(1L);
        when(second.getId()).thenReturn(2L);
        when(first.getName()).thenReturn("Mango");
        when(second.getName()).thenReturn("Avocado");
        when(first.getPriceInr()).thenReturn(new BigDecimal("12.34"));
        when(first.getCategoryName()).thenReturn("Fruit");
        when(products.search(isNull(), eq("Fruit"), isNull(), isNull(), isNull(), any(Pageable.class)))
            .thenReturn(new org.springframework.data.domain.PageImpl<>(java.util.List.of(first, second)));
        var a = mock(ProductImageRepository.ImageRow.class);
        var b = mock(ProductImageRepository.ImageRow.class);
        when(a.getProductId()).thenReturn(1L);
        when(a.getUrl()).thenReturn("https://example.com/first.jpg");
        when(b.getProductId()).thenReturn(1L);
        when(b.getUrl()).thenReturn("https://example.com/second.jpg");
        when(images.findOrdered(java.util.List.of(1L, 2L))).thenReturn(java.util.List.of(a, b));

        mvc.perform(get("/api/public/products").param("categoryName", "Fruit"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.content[0].priceInr").value(12.34))
            .andExpect(jsonPath("$.content[0].categoryName").value("Fruit"))
            .andExpect(jsonPath("$.content[0].imageUrls[0]").value("https://example.com/first.jpg"))
            .andExpect(jsonPath("$.content[0].imageUrls[1]").value("https://example.com/second.jpg"))
            .andExpect(jsonPath("$.content[1].imageUrls").isEmpty())
            .andExpect(jsonPath("$.content[0].category").doesNotExist());
        verify(images).findOrdered(java.util.List.of(1L, 2L));
        verifyNoMoreInteractions(images);
    }
}
