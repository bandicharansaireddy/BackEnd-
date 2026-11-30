package com.freshmart.api.catalog;

import jakarta.persistence.*;

@Entity
@Table(name = "product_images")
public class ProductImage {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id", nullable = false)
    private Product product;
    @Column(name = "image_url", nullable = false, length = 500)
    private String url;
    @Column(nullable = false)
    private int position;

    protected ProductImage() { }

    ProductImage(Product product, String url) {
        this.product = product;
        this.url = url;
        this.position = 0;
    }

    void updateUrl(String url) { this.url = url; }
}
