package com.freshmart.api.commerce.order;

import com.freshmart.api.catalog.ProductImageRepository;
import com.freshmart.api.user.UserRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@Transactional(readOnly = true)
public class OrderHistoryService {
    private final OrderRepository orders;
    private final UserRepository users;
    private final ProductImageRepository images;

    public OrderHistoryService(OrderRepository orders, UserRepository users, ProductImageRepository images) {
        this.orders = orders;
        this.users = users;
        this.images = images;
    }

    public OrderDtos.History list(Long owner, int page, int size) {
        if (page < 0 || size < 1 || size > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid page size or number");
        }
        var user = users.findByIdAndActiveTrue(owner).orElseThrow(
            () -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required"));
        var pageOfIds = orders.findPaidHistoryIds(owner, PageRequest.of(page, size));
        var rows = pageOfIds.isEmpty() ? List.<Order>of() : orders.findPaidHistoryWithItems(owner, pageOfIds.getContent());
        var byId = rows.stream().collect(Collectors.toMap(Order::getId, Function.identity()));
        var firstImages = firstImages(rows);
        var history = pageOfIds.getContent().stream().map(byId::get).filter(java.util.Objects::nonNull)
            .map(order -> OrderDtos.Purchase.from(order, firstImages)).toList();
        return new OrderDtos.History(user.getUsername(), history, pageOfIds.getNumber(), pageOfIds.getSize(),
            pageOfIds.getTotalElements(), pageOfIds.getTotalPages(), pageOfIds.isFirst(), pageOfIds.isLast(), history.isEmpty());
    }

    public OrderDtos.Purchase get(Long owner, Long id) {
        var rows = orders.findPaidHistoryWithItems(owner, List.of(id));
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found");
        }
        return OrderDtos.Purchase.from(rows.get(0), firstImages(rows));
    }

    private Map<Long, String> firstImages(List<Order> rows) {
        var productIds = rows.stream().flatMap(order -> order.getItems().stream())
            .map(OrderItem::getProductId).distinct().toList();
        Map<Long, String> first = new HashMap<>();
        if (!productIds.isEmpty()) {
            for (var image : images.findOrdered(productIds)) {
                if (image.getUrl() != null && !image.getUrl().isBlank()) {
                    first.putIfAbsent(image.getProductId(), image.getUrl());
                }
            }
        }
        return first;
    }
}
