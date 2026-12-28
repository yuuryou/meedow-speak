package app.meedow.stt;
import org.junit.Test;
import static org.junit.Assert.*;
public class ErrorLogTest {
    @Test public void boundsLog() {
        String log="";
        for(int i=0;i<45;i++) log=ErrorLog.append(log,"event"+i);
        assertEquals(30,log.split("\n").length);
        assertTrue(log.startsWith("event15\n"));
        assertTrue(log.endsWith("event44"));
    }
}
