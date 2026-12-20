package twitter;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class AuthTest {
 @Test void fixedExpiry(){assertEquals(259201,Auth.expiry(1));assertTrue(Auth.cookie("token",259200).isHttpOnly());}
 @Test void normalize(){assertEquals("alice",Auth.normalize(" Alice "));assertThrows(RuntimeException.class,()->Auth.password("short"));}
}
