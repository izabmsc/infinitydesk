package br.com.infinitydesk;
import org.junit.jupiter.api.Test;
import java.net.URI;
import static org.junit.jupiter.api.Assertions.*;

class MicrosoftCatalogTest {
    private final String id="4d83ea6c-2f23-4306-a57b-3b4bf5c19735";
    @Test void parsesActualCatalogRowLayout() throws Exception {
        String html="<tr id=\""+id+"_R0\"><td id=\""+id+"_C1_R0\"><a>Goodix - Biometric - 3.21.38.800</a></td><td id=\""+id+"_C2_R0\">Windows 10 &amp; later</td><td id=\""+id+"_C3_R0\">Drivers (Other Hardware)</td><td id=\""+id+"_C4_R0\">10/25/2023</td><td><span id=\""+id+"_size\">888 KB</span></td></tr>";
        var rows=MicrosoftCatalog.parseSearch(html);
        assertEquals(1,rows.size());assertEquals(id,rows.get(0).id());assertEquals("Windows 10 & later",rows.get(0).products());
    }
    @Test void parsesDownloadUrlAndOfficialHash() throws Exception {
        String data="downloadInformation[0].files[0].url = 'https://catalog.s.download.windowsupdate.com/path/driver.cab';downloadInformation[0].files[0].sha256 = 'IyDmDWwVWSozgyGTzl5cGZrnVm/XAaSYd6NwSUYAkoY=';downloadInformation[0].files[0].fileName = 'driver.cab';";
        var result=MicrosoftCatalog.parseDownloads(data);assertEquals(1,result.size());assertEquals("driver.cab",result.get(0).name());assertFalse(result.get(0).sha256().isBlank());
    }
    @Test void rejectsDownloadFromUnrelatedHost() { assertThrows(java.io.IOException.class,()->MicrosoftCatalog.trusted(URI.create("https://download.windowsupdate.com.evil.test/driver.cab"))); }
    @Test void rejectsEmbeddedCredentials() { assertThrows(java.io.IOException.class,()->MicrosoftCatalog.trusted(URI.create("https://user:pass@download.windowsupdate.com/driver.cab"))); }
    @Test void catalogErrorsNeverBecomeFakeDownloadLinks() { assertThrows(java.io.IOException.class,()->MicrosoftCatalog.parseDownloads("<html>The update requested could not be found.</html>")); }
    @Test void searchesExactIdBeforeRemovingRevision() throws Exception {
        var queries=MicrosoftCatalog.queries("USB\\VID_27C6&PID_538D&REV_0100");assertEquals("USB\\VID_27C6&PID_538D&REV_0100",queries.get(0));assertTrue(queries.contains("USB\\VID_27C6&PID_538D"));
    }
    @Test void changedCatalogLayoutRaisesAnError() { assertThrows(java.io.IOException.class,()->MicrosoftCatalog.parseSearch("<html>Maintenance</html>")); }
}
