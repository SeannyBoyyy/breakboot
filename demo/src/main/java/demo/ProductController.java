package demo;

import demo.ProductService.Product;
import java.util.List;
import org.springframework.web.bind.annotation.*;

@RestController
public class ProductController {
    private final ProductService service;

    ProductController(ProductService service) {
        this.service = service;
    }

    @GetMapping("/products")
    List<Product> all() { return service.all(); }

    @GetMapping("/products/{id}")
    Product one(@PathVariable("id") int id) { return service.find(id); }

    @GetMapping("/products/in-stock")
    List<Product> inStock() { return service.inStock(); }

    @GetMapping("/products/category/{name}")
    List<Product> byCategory(@PathVariable("name") String name) { return service.byCategory(name); }

    @GetMapping("/products/under/{max}")
    List<Product> under(@PathVariable("max") int max) { return service.under(max); }

    @GetMapping("/products/cheapest")
    List<Product> cheapest() { return service.cheapest(); }

    @GetMapping("/products/{id}/total/{qty}")
    int total(@PathVariable("id") int id, @PathVariable("qty") int qty) { return service.total(id, qty); }
}
