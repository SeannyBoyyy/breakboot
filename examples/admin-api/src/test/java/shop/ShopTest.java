package shop;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.URI;
import java.net.http.*;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

// These tests all pass, but two protections have no test. BreakBoot's scan finds them.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ShopTest {
    @Value("${local.server.port}")
    int port;

    int status(String method, String path, String user, String json) throws Exception {
        var body = json == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json);
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .method(method, body)
                .header("Content-Type", "application/json");
        if (user != null) {
            String login = Base64.getEncoder().encodeToString((user + ":pw").getBytes());
            request.header("Authorization", "Basic " + login);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    String order(String product) {
        return "{\"product\":\"" + product + "\",\"quantity\":1}";
    }

    @Test
    void adminSeesTheReport() throws Exception {
        assertEquals(200, status("GET", "/admin/report", "boss", null));
    }

    @Test
    void userCannotSeeTheReport() throws Exception {
        assertEquals(403, status("GET", "/admin/report", "ana", null));
    }

    @Test
    void orderingNeedsALogin() throws Exception {
        assertEquals(401, status("POST", "/orders", null, order("Mouse")));
    }

    @Test
    void userCanOrder() throws Exception {
        assertEquals(200, status("POST", "/orders", "ana", order("Mouse")));
    }

    @Test
    void blankProductIsRejected() throws Exception {
        assertEquals(400, status("POST", "/orders", "ana", order("")));
    }

    @Test
    void adminCanDelete() throws Exception {
        assertEquals(200, status("DELETE", "/products/Mouse", "boss", null));
    }
}
