package br.com.infinitydesk;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;

class CabValidatorTest {
    @TempDir Path temp;
    Path cabinet(String... names) throws Exception {
        int length=44;for(String name:names)length+=17+name.length();
        var b=ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0,0x4643534d);b.putInt(8,length);b.putInt(16,44);b.putShort(26,(short)1);b.putShort(28,(short)names.length);b.position(44);
        for(String name:names){b.putInt(10).putInt(0).putShort((short)0).putShort((short)0).putShort((short)0).putShort((short)0).put(name.getBytes(StandardCharsets.US_ASCII)).put((byte)0);}
        Path file=Files.createTempFile(temp,"cab-",".cab");Files.write(file,b.array());return file;
    }
    @Test void acceptsSafeFileTable() throws Exception { CabValidator.validate(cabinet("driver.inf","driver.cat")); }
    @Test void rejectsPathTraversalBeforeExtraction() throws Exception { assertThrows(java.io.IOException.class,()->CabValidator.validate(cabinet("../outside.inf"))); }
    @Test void rejectsAbsoluteWindowsPath() throws Exception { assertThrows(java.io.IOException.class,()->CabValidator.validate(cabinet("C:\\outside.inf"))); }
    @Test void rejectsCaseInsensitiveCollisions() throws Exception { assertThrows(java.io.IOException.class,()->CabValidator.validate(cabinet("driver.inf","DRIVER.INF"))); }
    @Test void rejectsHtmlPretendingToBeCabinet() throws Exception {Path f=temp.resolve("fake.cab");Files.writeString(f,"<html>this is not a real driver cabinet</html>");assertThrows(java.io.IOException.class,()->CabValidator.validate(f));}
}
