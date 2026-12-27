package demo;

import static org.junit.jupiter.api.Assertions.*;

import java.net.URI;
import java.net.http.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ProductTest {
    @Value("${local.server.port}")
    int port;

    String get(String path) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build();
        var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode());
        return response.body();
    }

    @Test
    void listsProducts() throws Exception {
        assertTrue(get("/products").contains("Keyboard"));
    }

    @Test
    void findsProduct() throws Exception {
        assertTrue(get("/products/2").contains("Mouse"));
    }

    @Test
    void showsOnlyInStock() throws Exception {
        String body = get("/products/in-stock");
        assertTrue(body.contains("Keyboard"));
        assertFalse(body.contains("Mouse"));
    }

    @Test
    void filtersByCategory() throws Exception {
        assertTrue(get("/products/category/tech").contains("Mouse"));
    }

    @Test
    void includesExactPrice() throws Exception {
        assertTrue(get("/products/under/20").contains("Mouse"));
    }

    @Test
    void findsCheapest() throws Exception {
        assertTrue(get("/products/cheapest").contains("Mug"));
    }

    @Test
    void addsUpTotal() throws Exception {
        assertEquals("150", get("/products/1/total/3"));
    }
}
