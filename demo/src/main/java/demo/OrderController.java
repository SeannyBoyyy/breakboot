package demo;

import demo.OrderRepository.Order;
import java.util.List;
import org.springframework.web.bind.annotation.*;

@RestController
public class OrderController {
    private final OrderService service;

    OrderController(OrderService service) {
        this.service = service;
    }

    @GetMapping("/users/{name}/orders")
    List<Order> orders(@PathVariable("name") String name) { return service.forUser(name); }

    @GetMapping("/users/{name}/spent")
    int spent(@PathVariable("name") String name) { return service.spent(name); }

    @GetMapping("/users/{name}/vip")
    boolean vip(@PathVariable("name") String name) { return service.isVip(name); }

    @GetMapping("/users/{name}/shipping")
    int shipping(@PathVariable("name") String name) { return service.shipping(name); }

    @PostMapping("/orders")
    Order place(@RequestBody Order order) {
        return service.place(order.userId(), order.productId(), order.quantity());
    }
}
