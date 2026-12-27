package shop;

import jakarta.validation.Valid;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
public class ShopController {
    private final List<String> products = new CopyOnWriteArrayList<>(List.of("Keyboard", "Mouse"));

    @GetMapping("/admin/report")
    public String report() {
        return "products: " + products.size();
    }

    @DeleteMapping("/products/{name}")
    @PreAuthorize("hasRole('ADMIN')")
    public void delete(@PathVariable("name") String name) {
        products.remove(name);
    }

    @PostMapping("/orders")
    public String order(@Valid @RequestBody OrderRequest request) {
        return "ordered " + request.quantity() + " x " + request.product();
    }
}
