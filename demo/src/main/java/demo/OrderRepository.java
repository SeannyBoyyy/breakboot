package demo;

import java.util.*;
import org.springframework.stereotype.Repository;

@Repository
public class OrderRepository {
    public record Order(int id, int userId, int productId, int quantity) {}

    private final List<Order> orders = new ArrayList<>(List.of(
            new Order(1, 1, 1, 1), new Order(2, 1, 3, 4), new Order(3, 2, 2, 1)));

    public List<Order> all() {
        return List.copyOf(orders);
    }

    public Order add(int userId, int productId, int quantity) {
        var order = new Order(orders.size() + 1, userId, productId, quantity);
        orders.add(order);
        return order;
    }
}
