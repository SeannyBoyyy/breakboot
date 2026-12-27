package demo;

import static org.junit.jupiter.api.Assertions.*;

import java.net.URI;
import java.net.http.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OrderTest {
    @Value("${local.server.port}")
    int port;

    String send(String path, String json) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (json != null) {
            request.header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json));
        }
        var response = HttpClient.newHttpClient()
                .send(request.build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode());
        return response.body();
    }

    // Orders are placed for Ben so that Ana's totals never change
    String order(int quantity) throws Exception {
        return send("/orders", "{\"id\":0,\"userId\":2,\"productId\":3,\"quantity\":" + quantity + "}");
    }

    @Test void listsOrders() throws Exception {
        assertTrue(send("/users/Ana/orders", null).contains("\"quantity\":4"));
    }

    @Test void addsUpSpending() throws Exception {
        assertEquals("90", send("/users/Ana/spent", null));
    }

    @Test void marksVip() throws Exception {
        assertEquals("true", send("/users/Ana/vip", null));
    }

    @Test void capsShipping() throws Exception {
        assertEquals("8", send("/users/Ana/shipping", null));
    }

    @Test void acceptsStockedOrder() throws Exception {
        assertTrue(order(5).contains("\"quantity\":5"));
    }

    @Test void rejectsTooMany() throws Exception {
        assertEquals("", order(99));
    }
}
