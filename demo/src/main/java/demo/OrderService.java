package demo;

import demo.OrderRepository.Order;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class OrderService {
    private final OrderRepository orders;
    private final UserRepository users;
    private final ProductService products;

    public OrderService(OrderRepository orders, UserRepository users, ProductService products) {
        this.orders = orders;
        this.users = users;
        this.products = products;
    }

    public List<Order> forUser(String name) {
        int id = users.byName(name).id();
        return orders.all().stream().filter(o -> o.userId() == id).toList();
    }

    public int spent(String name) {
        return forUser(name).stream()
                .mapToInt(o -> products.total(o.productId(), o.quantity()))
                .sum();
    }

    public boolean isVip(String name) {
        if (spent(name) >= 90) {
            return true;
        }
        return false;
    }

    public int shipping(String name) {
        return Math.min(forUser(name).size() * 5, 8);
    }

    public Order place(int userId, int productId, int quantity) {
        var product = products.find(productId);
        boolean valid = product != null && quantity > 0 && quantity <= product.stock();
        return valid ? orders.add(userId, productId, quantity) : null;
    }
}
