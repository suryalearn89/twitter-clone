package twitter;
import java.util.*;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class TrendsTest {
 @Test void normalizesAndDeduplicates(){
    assertEquals(Set.of("#java","#東京","#café"),Trends.extract("#Java, #JAVA #東京! ＃café x#bad"));
 }
 @Test void hourAndDay(){
    for(int hours:List.of(1,24)){
        var window=new Trends.Window(Duration.ofHours(hours));
        assertEquals(hours*12,window.buckets());
        assertEquals(hours*3600+300,window.ttl());
        assertTrue(window.included(1000,1000));
        assertTrue(window.included(1001-hours*12,1000));
        assertFalse(window.included(1000-hours*12,1000));
        assertFalse(window.included(1001,1000));
    }
 }
 @Test void invalidWindows(){
    for(var duration:List.of(Duration.ZERO,Duration.ofMinutes(-5),Duration.ofMinutes(7),
        Duration.ofMinutes(5).plusNanos(1),Duration.ofHours(25)))
        assertThrows(IllegalArgumentException.class,()->new Trends.Window(duration));
    assertEquals(1,new Trends.Window(Duration.ofMinutes(5)).buckets());
 }
 @Test void globallyPopularEvenOutsideLocalTopTen(){
    var groups=new ArrayList<Map<String,Long>>();
    for(int i=0;i<16;i++){
        var shard=new HashMap<String,Long>();
        for(int j=0;j<10;j++)shard.put("#"+i+"x"+j,11L);
        shard.put("#shared",10L);
        groups.add(shard);
    }
    var top=Trends.rank(groups);
    assertEquals(10,top.size());assertEquals(new Trends.Tag("#shared",160),top.getFirst());
 }
}
