package com.freshmart.api.admin;

import com.freshmart.api.catalog.*;
import com.freshmart.api.admin.business.BusinessReportService;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.freshmart.api.commerce.order.*;
import com.freshmart.api.user.UserRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Set;

@RestController @RequestMapping({"/api/admin", "/admin"}) @PreAuthorize("hasRole('ADMIN')")
public class AdminController {
 private final ProductRepository products; private final CategoryRepository categories; private final OrderRepository orders; private final UserRepository users; private final CatalogService catalog; private final BusinessReportService reports;
 public AdminController(ProductRepository products,CategoryRepository categories,OrderRepository orders,UserRepository users,CatalogService catalog,BusinessReportService reports){this.products=products;this.categories=categories;this.orders=orders;this.users=users;this.catalog=catalog;this.reports=reports;}
 public record ProductInput(@NotNull Long categoryId,@NotBlank @Size(max=120) String name,@NotBlank @Size(max=1000) String description,@NotNull @DecimalMin("0.00") @Digits(integer=8,fraction=2) BigDecimal priceInr,@NotBlank @Size(max=40) String unit,@Min(0) @Max(100000) int stockQuantity,@Size(max=500) String imageUrl,Boolean active){}
 public record AddProductInput(@NotNull @Positive Long categoryId,
     @NotBlank @Size(max=120) String name, @NotBlank @Size(max=1000) String description,
     @NotNull @DecimalMin("0.01") @Digits(integer=8,fraction=2) BigDecimal priceInr,
     @Size(max=40) String unit,
     @NotNull @DecimalMin("0") @DecimalMax("100000") @Digits(integer=6,fraction=0) BigDecimal stockQuantity,
     @NotBlank @Size(max=500) String imageUrl){}
 public record CategoryInput(@NotBlank @Size(max=80) String name,@NotBlank @Pattern(regexp="[a-z0-9]+(?:-[a-z0-9]+)*") @Size(max=90) String slug){}
 public record StatusInput(@NotBlank String status){}
 public record UserSummary(Long id,String fullName,String email,String mobile,String role,Instant createdAt){}
 public record Dashboard(long products, long users, long orders, long pendingOrders, long paidOrders,
     @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal collectedRevenueInr, long undatedPaidOrders) {}
 @GetMapping("/dashboard") @Transactional(readOnly=true, isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
 public Dashboard dashboard() {
     var revenue = reports.dashboardRevenue();
     return new Dashboard(products.count(), users.countByActiveTrue(), orders.count(), orders.countByStatus("PLACED"),
         revenue.paidOrderCount(), revenue.collectedRevenueInr(), revenue.undatedPaidOrderCount());
 }
 @PostMapping("/products") @Transactional
 public ProductResponse createProduct(@Valid @RequestBody ProductInput in) {
     return saveProduct(in.categoryId(), in.name(), in.description(), in.priceInr(),
         in.unit(), in.stockQuantity(), in.imageUrl());
 }

 @PostMapping("/products/add") @ResponseStatus(HttpStatus.CREATED) @Transactional
 public ProductResponse addProduct(@Valid @RequestBody AddProductInput in) {
     String image = in.imageUrl().trim();
     try {
         var url = java.net.URI.create(image);
         if (!("http".equalsIgnoreCase(url.getScheme()) || "https".equalsIgnoreCase(url.getScheme()))
             || url.getHost() == null || url.getUserInfo() != null) {
             throw new IllegalArgumentException();
         }
     } catch (IllegalArgumentException ex) {
         throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Image link must be an HTTP or HTTPS URL.");
     }
     String unit = in.unit() == null ? "each" : in.unit().strip();
     if (unit.isBlank() || unit.chars().anyMatch(Character::isISOControl)) {
         throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unit must contain valid text.");
     }
     return saveProduct(in.categoryId(), in.name(), in.description(), in.priceInr(),
         unit, in.stockQuantity().intValueExact(), image);
 }

 private ProductResponse saveProduct(Long categoryId, String name, String description, BigDecimal price,
     String unit, int stock, String image) {
     return catalog.syncPrimaryImage(products.save(new Product(category(categoryId), name.strip(),
         description.strip(), price, unit, stock, image)));
 }

 @PutMapping("/products/{id}") @Transactional
 public ProductResponse updateProduct(@PathVariable Long id, @Valid @RequestBody ProductInput in) {
     Product product = lockProduct(id);
     if (!product.isActive())
         throw new ResponseStatusException(HttpStatus.CONFLICT, "Deleted products cannot be edited.");
     if (Boolean.FALSE.equals(in.active())) deactivate(product);
     product.update(category(in.categoryId()), in.name().trim(), in.description().trim(), in.priceInr(),
         in.unit().trim(), in.stockQuantity(), in.imageUrl(), product.isActive());
     return catalog.syncPrimaryImage(product);
 }

 @DeleteMapping("/products/delete") @ResponseStatus(HttpStatus.NO_CONTENT) @Transactional
 public void deleteProduct(@RequestParam(required=false) Long productId) {
     deactivate(lockProduct(productId));
 }

 @DeleteMapping("/products/{id}") @Transactional
 public void deactivateProduct(@PathVariable Long id) {
     deactivate(lockProduct(id));
 }

 private Product lockProduct(Long id) {
     if (id == null || id <= 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Product ID must be positive.");
     return products.findByIdForUpdate(id).orElseThrow(() -> missing("Product not found"));
 }

 private void deactivate(Product product) {
     // Checkout reservation, completion and cart writes serialize with deletion on this product row.
     if (products.findUnresolvedCheckout(product.getId()).isPresent()) {
         throw new ResponseStatusException(HttpStatus.CONFLICT,
             "This product belongs to an unresolved checkout. Resolve the payment before deleting it.");
     }
     product.deactivate();
     products.removeFromCarts(product.getId());
 }
 @PostMapping("/categories") @Transactional public CategoryResponse createCategory(@Valid @RequestBody CategoryInput in){return CategoryResponse.from(categories.save(new Category(in.name().trim(),in.slug())));}
 @GetMapping("/orders") @Transactional(readOnly=true) public PageResponse<OrderDtos.OrderResponse> listOrders(@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size){if(page<0||size<1||size>100)throw badPage();return PageResponse.from(orders.findAll(PageRequest.of(page,size,Sort.by("createdAt").descending())),OrderDtos.OrderResponse::from);}
 @PatchMapping("/orders/{id}/status") @Transactional public OrderDtos.OrderResponse updateOrder(@PathVariable Long id,@Valid @RequestBody StatusInput in){Order order=orders.findByIdForUpdateWithItems(id).orElseThrow(()->missing("Order not found"));String current=order.getStatus(),next=in.status();boolean allowed=switch(current){case "PLACED"->Set.of("PROCESSING","CANCELLED").contains(next);case "PROCESSING"->Set.of("READY","CANCELLED").contains(next);case "READY"->Set.of("DELIVERED").contains(next);default->false;};if(!allowed)throw new ResponseStatusException(HttpStatus.CONFLICT,"Invalid order status transition");if(next.equals("CANCELLED")){for(var item:order.getItems().stream().sorted(java.util.Comparator.comparing(OrderItem::getProductId)).toList()){var product=products.findByIdForUpdate(item.getProductId()).orElseThrow(()->missing("Product not found"));product.setStockQuantity(product.getStockQuantity()+item.getQuantity());}}order.setStatus(next);return OrderDtos.OrderResponse.from(order);}
 @GetMapping("/users") @Transactional(readOnly=true) public PageResponse<UserSummary> listUsers(@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size){if(page<0||size<1||size>100)throw badPage();return PageResponse.from(users.findAll(PageRequest.of(page,size,Sort.by("createdAt").descending())),u->new UserSummary(u.getId(),u.getFullName(),u.getEmail(),u.getMobile(),u.getRole(),u.getCreatedAt()));}
 private Category category(Long id){return categories.findById(id).orElseThrow(()->missing("Category not found"));}
 private static ResponseStatusException missing(String m){return new ResponseStatusException(HttpStatus.NOT_FOUND,m);}
 private static ResponseStatusException badPage(){return new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid page size or number");}
}
