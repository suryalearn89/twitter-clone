import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.*;
import org.yaml.snakeyaml.*;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import static org.junit.jupiter.api.Assertions.*;

class InfrastructureTest {
    Map<String, Map<String, Object>> services;
    Map<String, ?> volumes;

    @BeforeEach
    void parse() throws IOException {
        var options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        var yaml = new Yaml(new SafeConstructor(options));
        Map<String, Map<String, Map<String, Object>>> root =
            yaml.load(Files.readString(Path.of("compose.yaml")));
        services = root.get("services");
        volumes = root.get("volumes");
    }

    @Test
    void singleApplicationContainer() throws IOException {
        Map<String,Map<String,Map<String,Object>>> overlay =
            new Yaml(new SafeConstructor(new LoaderOptions())).load(Files.readString(Path.of("compose.app.yaml")));
        assertEquals(Set.of("app"),overlay.get("services").keySet());
        var app=overlay.get("services").get("app");
        assertEquals(List.of("127.0.0.1:8080:8080"),app.get("ports"));
        assertEquals(Set.of("registry","shard0","shard1","redis","cassandra","kafka"),
            ((Map<?,?>)app.get("depends_on")).keySet());
    }

    @Test
    void independentPersistentStoresWithHealthChecks() {
        assertEquals(Set.of("registry","shard0","shard1","redis","kafka","cassandra",
            "search","grafana","prometheus"), services.keySet());
        assertEquals(services.keySet(), volumes.keySet());
        services.forEach((name, service) -> {
            assertTrue(((List<?>) service.get("volumes")).getFirst().toString().startsWith(name + ":/"), name);
            assertNotNull(((Map<?,?>) service.get("healthcheck")).get("test"), name);
        });
    }

    @Test
    void loopbackOnlyAndDistinctHostPorts() {
        var ports = new HashSet<String>();
        services.values().forEach(service -> {
            for (var binding : (List<?>) service.get("ports")) {
                var parts = binding.toString().split(":");
                assertEquals(3, parts.length);
                assertEquals("127.0.0.1", parts[0]);
                assertTrue(ports.add(parts[1]), binding.toString());
            }
        });
    }

    @Test
    void credentialsMustComeFromRequiredVariables() {
        for (String name : List.of("registry","shard0","shard1","grafana")) {
            var env = (Map<?,?>) services.get(name).get("environment");
            var keys = switch (name) {
                case "grafana" -> List.of("GF_SECURITY_ADMIN_PASSWORD");
                default -> List.of("MYSQL_ROOT_PASSWORD");
            };
            for (String key : keys)
                assertTrue(String.valueOf(env.get(key)).matches("[$][{][A-Z_]+:[?].+[}]"), key);
        }
    }

    @Test
    void brokerRoutesBothHostAndContainerClients() {
        var broker = services.get("kafka");
        var env = (Map<?,?>) broker.get("environment");
        assertEquals("INTERNAL://kafka:29092,EXTERNAL://localhost:9092",
            env.get("KAFKA_ADVERTISED_LISTENERS"));
        assertEquals(List.of("127.0.0.1:9092:9092"), broker.get("ports"));
        assertEquals("1", env.get("KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR"));
    }
}
