package twitter;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class MediaTest {
 @Test void sizeAndType(){
    assertThrows(RuntimeException.class,()->Media.validate(new Media.Request("image/svg+xml",123)));
    assertThrows(RuntimeException.class,()->Media.validate(new Media.Request("image/png",8388609)));
    Media.validate(new Media.Request("video/mp4",33554432));
 }
 @Test void rejectsMimeMismatch(){
    var bytes=java.util.HexFormat.of().parseHex("89504e470d0a1a0a00000000");
    assertTrue(Media.signature(bytes,"image/png"));
    assertFalse(Media.signature(bytes,"video/mp4"));
    assertFalse(Media.signature(new byte[1],"image/png"));
 }
}
