package demo;

import java.util.List;
import org.springframework.stereotype.Repository;

@Repository
public class UserRepository {
    public record User(int id, String name) {}

    private final List<User> users = List.of(new User(1, "Ana"), new User(2, "Ben"));

    public User byName(String name) {
        return users.stream().filter(u -> u.name().equals(name)).findFirst().orElse(null);
    }
}
