package br.com.infinitydesk;

import org.junit.jupiter.api.Test;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class DriverIdentificationTest {
    @Test void pcieIsExplainedAsChipsetRatherThanCpu() {
        var type=DriverCategory.identify("System","Intel(R) Xeon E3 Core PCIe Controller (x16) - 1901","PCI\\VEN_8086&DEV_1901");
        assertEquals("Chipset / PCI Express",type.name());
        assertEquals("Controlador PCI Express — Intel",type.title());
        assertTrue(type.purpose().contains("placa de vídeo"));
    }
    @Test void categoriesUseWindowsDeviceClass() {
        assertEquals("Rede",DriverCategory.identify("Net","Adapter","").name());
        assertEquals("Vídeo",DriverCategory.identify("Display","Adapter","").name());
        assertEquals("Áudio",DriverCategory.identify("MEDIA","Realtek","").name());
        assertEquals("Biometria",DriverCategory.identify("Biometric","Goodix fingerprint","").name());
        assertEquals("Categoria não identificada",DriverCategory.identify("Unknown","Unidentified","").name());
    }
    private CatalogRecommendation.Match match(String action,String fingerprint,boolean compatible) {
        return new CatalogRecommendation.Match(new WindowsService.Result(Map.of("package.0.action",action,"package.0.compatible",Boolean.toString(compatible),"package.0.fingerprint",fingerprint),Path.of(".")),0);
    }
    @Test void onlyExplicitlyApprovedActionsCanBeRecommended() {
        for(String action:List.of("older","current","disabled","unverified",""))
            assertTrue(CatalogRecommendation.unique(List.of(match(action,"a",true))).isEmpty());
        for(String action:List.of("install","update","reinstall"))
            assertTrue(CatalogRecommendation.unique(List.of(match(action,"a",true))).isPresent());
        assertTrue(CatalogRecommendation.unique(List.of(match("update","a",false))).isEmpty());
        assertTrue(CatalogRecommendation.unique(List.of(match("update","",true))).isEmpty());
    }
    @Test void duplicateVariantsCollapseButAmbiguousPackagesAreBlocked() {
        var approved=match("update","identical-inf-and-cat",true);
        assertTrue(CatalogRecommendation.unique(List.of(approved,approved)).isPresent());
        assertTrue(CatalogRecommendation.unique(List.of(approved,match("update","different-inf-or-cat",true))).isEmpty());
    }
}
