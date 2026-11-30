package com.freshmart.api.commerce.order;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
public final class OrderDtos {
 private OrderDtos(){}
 public record CheckoutRequest(@NotNull @Positive Long addressId){}
 public record Item(Long productId,String name,String unit,BigDecimal unitPriceInr,int quantity,BigDecimal lineTotalInr){
  public static Item from(OrderItem item){return new Item(item.getProductId(),item.getProductName(),item.getUnit(),item.getUnitPriceInr(),item.getQuantity(),item.getUnitPriceInr().multiply(BigDecimal.valueOf(item.getQuantity())));}
 }
 public record OrderResponse(Long id,String status,String paymentStatus,BigDecimal subtotalInr,BigDecimal deliveryFeeInr,BigDecimal totalInr,String fullName,String mobile,String addressLine,String city,String pincode,Instant createdAt,List<Item> items){
  public static OrderResponse from(Order order){return new OrderResponse(order.getId(),order.getStatus(),order.getPaymentStatus(),order.getSubtotalInr(),order.getDeliveryFeeInr(),order.getTotalInr(),order.getFullName(),order.getMobile(),order.getAddressLine(),order.getCity(),order.getPincode(),order.getCreatedAt(),order.getItems().stream().map(Item::from).toList());}
 }
 public record PurchasedItem(Long productId, String name, String description, String imageUrl, String unit,
                             BigDecimal unitPriceInr, int quantity, BigDecimal lineTotalInr) {
  static PurchasedItem from(OrderItem item, java.util.Map<Long, String> firstImages) {
   var product = item.getProduct();
   var snapshot = Item.from(item);
   return new PurchasedItem(snapshot.productId(), snapshot.name(), product.getDescription(),
       firstImages.getOrDefault(snapshot.productId(), product.getImageUrl()), snapshot.unit(),
       snapshot.unitPriceInr(), snapshot.quantity(), snapshot.lineTotalInr());
  }
 }

 public record Purchase(Long id, String status, String paymentStatus, BigDecimal subtotalInr,
                        BigDecimal deliveryFeeInr, BigDecimal totalInr, Instant createdAt,
                        List<PurchasedItem> items) {
  static Purchase from(Order order, java.util.Map<Long, String> firstImages) {
   var items = order.getItems().stream().sorted(java.util.Comparator.comparing(OrderItem::getId))
       .map(item -> PurchasedItem.from(item, firstImages)).toList();
   return new Purchase(order.getId(), order.getStatus(), order.getPaymentStatus(), order.getSubtotalInr(),
       order.getDeliveryFeeInr(), order.getTotalInr(), order.getCreatedAt(), items);
  }
 }

 public record History(String username, List<Purchase> orders, int number, int size, long totalElements,
                       int totalPages, boolean first, boolean last, boolean empty) {
  @com.fasterxml.jackson.annotation.JsonProperty("content")
  public List<Purchase> legacyContent() { return orders; }
 }
}
