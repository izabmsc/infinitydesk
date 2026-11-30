package br.com.infinitydesk;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/** Inventário somente leitura, sem elevação, sem rede e sem alterar o Windows. */
record DeviceInfo(String name, String brand, String cpu, String ram, String gpu, boolean complete, boolean laptop) {
    static DeviceInfo fallback() {
        String name = System.getenv("COMPUTERNAME");
        String ram = "Não disponível";
        var bean = java.lang.management.ManagementFactory.getOperatingSystemMXBean();
        if (bean instanceof com.sun.management.OperatingSystemMXBean os) {
            ram = String.format(Locale.forLanguageTag("pt-BR"), "%.1f GB", os.getTotalMemorySize() / 1073741824.0);
        }
        return new DeviceInfo(name == null || name.isBlank() ? "Meu computador" : name,
                "Não disponível", "Não disponível", ram, "Não disponível", false, false);
    }

    static DeviceInfo read() {
        DeviceInfo fallback = fallback();
        if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("windows")) return fallback;
        // Cada valor é codificado em Base64 UTF-8 para preservar acentos e evitar dependência de um parser JSON.
        String script = """
                $ErrorActionPreference = 'Stop'
                $system = Get-CimInstance Win32_ComputerSystem
                $installedRam = (Get-CimInstance Win32_PhysicalMemory | Measure-Object -Property Capacity -Sum).Sum
                if (-not $installedRam) { $installedRam = $system.TotalPhysicalMemory }
                $cpu = (Get-CimInstance Win32_Processor | ForEach-Object { $_.Name.Trim() }) -join ' / '
                $gpu = (Get-CimInstance Win32_VideoController | ForEach-Object { $_.Name.Trim() } | Select-Object -Unique) -join ' / '
                $values = [ordered]@{
                  name = $system.Name
                  brand = "$($system.Manufacturer) $($system.Model)".Trim()
                  cpu = $cpu
                  ram = ([double]$installedRam).ToString([cultureinfo]::InvariantCulture)
                  gpu = $gpu
                  laptop = [string]($system.PCSystemType -eq 2)
                }
                foreach ($key in $values.Keys) {
                  $text = [string]$values[$key]
                  $encoded = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($text))
                  [Console]::WriteLine($key + '=' + $encoded)
                }
                """;
        String encoded = Base64.getEncoder().encodeToString(script.getBytes(StandardCharsets.UTF_16LE));
        String windows = System.getenv("SystemRoot");
        String powershell = windows == null ? "powershell.exe" : windows + "\\System32\\WindowsPowerShell\\v1.0\\powershell.exe";
        Process process = null;
        try {
            process = new ProcessBuilder(powershell, "-NoLogo", "-NoProfile", "-NonInteractive", "-EncodedCommand", encoded)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            if (!process.waitFor(20, TimeUnit.SECONDS)) return fallback;
            if (process.exitValue() != 0) return fallback;
            var values = new HashMap<String, String>();
            for (String line : new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).lines().toList()) {
                int separator = line.indexOf('=');
                if (separator > 0) values.put(line.substring(0, separator),
                        new String(Base64.getDecoder().decode(line.substring(separator + 1).strip()), StandardCharsets.UTF_8).strip());
            }
            String ram = fallback.ram();
            if (values.containsKey("ram")) ram = String.format(Locale.forLanguageTag("pt-BR"), "%.1f GB", Double.parseDouble(values.get("ram")) / 1073741824.0);
            boolean complete = java.util.List.of("name", "brand", "cpu", "gpu").stream().allMatch(k -> !values.getOrDefault(k, "").isBlank());
            return new DeviceInfo(value(values, "name", fallback.name()), value(values, "brand", fallback.brand()),
                    value(values, "cpu", fallback.cpu()), ram, value(values, "gpu", fallback.gpu()), complete, Boolean.parseBoolean(values.getOrDefault("laptop", "false")));
        } catch (IOException | IllegalArgumentException ignored) {
            return fallback;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt(); return fallback;
        } finally {
            if (process != null && process.isAlive()) process.destroyForcibly();
        }
    }

    private static String value(java.util.Map<String, String> values, String key, String fallback) {
        String result = values.getOrDefault(key, ""); return result.isBlank() ? fallback : result;
    }
}
