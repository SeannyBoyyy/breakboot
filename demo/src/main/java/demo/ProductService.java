package demo;

import java.util.*;
import org.springframework.stereotype.Service;

@Service
public class ProductService {
    public record Product(int id, String name, String category, int price, int stock) {}

    private final List<Product> products = List.of(
            new Product(1, "Keyboard", "tech", 50, 1),
            new Product(2, "Mouse", "tech", 20, 0),
            new Product(3, "Mug", "home", 10, 5));

    public List<Product> all() {
        return products;
    }

    public Product find(int id) {
        return products.stream().filter(p -> p.id() == id).findFirst().orElse(null);
    }

    public List<Product> inStock() {
        return products.stream().filter(p -> p.stock() >= 1).toList();
    }

    public List<Product> byCategory(String category) {
        return products.stream().filter(p -> p.category().equals(category)).toList();
    }

    public List<Product> under(int max) {
        return products.stream().filter(p -> p.price() <= max).toList();
    }

    public List<Product> cheapest() {
        return products.stream().sorted(Comparator.comparingInt(Product::price)).limit(1).toList();
    }

    public int total(int id, int quantity) {
        return find(id).price() * quantity;
    }
}
