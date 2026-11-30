package br.com.infinitydesk;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;
import static org.junit.jupiter.api.Assertions.*;

class BackupArchiveTest {
    @TempDir Path temp;
    private final String inf = "drivers/oem1.inf/device.inf";
    private final byte[] driver = "[Version]\nSignature=\"$Windows NT$\"".getBytes(StandardCharsets.UTF_8);

    private Map<String,String> manifest() throws Exception {
        return new LinkedHashMap<>(Map.of("format","InfinityDesk","version","1","count","1","fileCount","1",
                "package.0.id","oem1.inf","package.0.inf",inf,"file.0.path",inf,
                "file.0.sha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(driver))));
    }
    private Path archive(Map<String,String> manifest, Map<String,byte[]> files) throws Exception {
        Path fields=Files.createTempFile(temp,"manifest-",".txt"); WindowsService.writeFields(fields,manifest);
        Path archive=Files.createTempFile(temp,"backup-",".pkgid");
        try(var out=new ZipOutputStream(Files.newOutputStream(archive))) {
            out.putNextEntry(new ZipEntry("manifest.idesk")); out.write(Files.readAllBytes(fields)); out.closeEntry();
            for(var entry:files.entrySet()) { out.putNextEntry(new ZipEntry(entry.getKey())); out.write(entry.getValue()); out.closeEntry(); }
        }
        return archive;
    }
    @Test void opensValidArchiveWithVerifiedFile() throws Exception {
        var result=BackupArchive.open(archive(manifest(),Map.of(inf,driver)),temp.resolve("imports"));
        assertArrayEquals(driver,Files.readAllBytes(result.folder().resolve(inf)));
        assertEquals("InfinityDesk",result.manifest().get("format"));
    }
    @Test void rejectsModifiedDriver() throws Exception {
        assertThrows(java.io.IOException.class,()->BackupArchive.open(archive(manifest(),Map.of(inf,new byte[]{1,2,3})),temp.resolve("imports")));
    }
    @Test void rejectsTraversalWithoutWritingOutsideImportFolder() throws Exception {
        assertThrows(java.io.IOException.class,()->BackupArchive.open(archive(manifest(),Map.of(inf,driver,"../outside.txt",driver)),temp.resolve("imports")));
        assertFalse(Files.exists(temp.resolve("outside.txt")));
    }
    @Test void rejectsMissingFile() throws Exception {
        assertThrows(java.io.IOException.class,()->BackupArchive.open(archive(manifest(),Map.of()),temp.resolve("imports")));
    }
    @Test void rejectsCaseInsensitivePathCollision() throws Exception {
        assertThrows(java.io.IOException.class,()->BackupArchive.open(archive(manifest(),Map.of(inf,driver,inf.toUpperCase(Locale.ROOT),driver)),temp.resolve("imports")));
    }
    @Test void rejectsUnsupportedVersion() throws Exception {
        var values=manifest(); values.put("version","999");
        assertThrows(java.io.IOException.class,()->BackupArchive.open(archive(values,Map.of(inf,driver)),temp.resolve("imports")));
    }
    @Test void refusesCleanupOutsideItsOwnedImportDirectory() throws Exception {
        Path untouched=Files.createDirectory(temp.resolve("my-documents")); Files.writeString(untouched.resolve("keep.txt"),"keep");
        assertThrows(java.io.IOException.class,()->BackupArchive.removeOwnedFolder(untouched,temp.resolve("imports")));
        assertEquals("keep",Files.readString(untouched.resolve("keep.txt")));
    }
    @Test void rejectsInfReferenceOutsideDeclaredPackage() throws Exception {
        var values=manifest(); values.put("package.0.inf","drivers/oem2.inf/device.inf");
        assertThrows(java.io.IOException.class,()->BackupArchive.open(archive(values,Map.of(inf,driver)),temp.resolve("imports")));
    }
    @Test void acceptsEmptySafetyInventoryWithoutOfferingPackages() throws Exception {
        var values=new LinkedHashMap<>(Map.of("format","InfinityDesk","version","1","count","0","fileCount","0"));
        var result=BackupArchive.open(archive(values,Map.of()),temp.resolve("imports"));
        assertEquals("0",result.manifest().get("count"));
    }
}
