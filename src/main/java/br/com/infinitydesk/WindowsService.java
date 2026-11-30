package br.com.infinitydesk;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Ponte local com operações fixas; nenhum comando vindo de arquivos de backup é executado. */
final class WindowsService {
    record Result(Map<String, String> fields, Path job) {
        String get(String key) { return fields.getOrDefault(key, ""); }
        int count() { return Integer.parseInt(fields.getOrDefault("count", "0")); }
    }
    static String powershell() {
        return Path.of(System.getenv().getOrDefault("SystemRoot", "C:\\Windows"), "System32", "WindowsPowerShell", "v1.0", "powershell.exe").toString();
    }
    static String literal(String text) { return "'" + text.replace("'", "''") + "'"; }
    static String encoded(String script) { return Base64.getEncoder().encodeToString(script.getBytes(StandardCharsets.UTF_16LE)); }

    static Result run(String operation, Map<String, String> arguments, boolean admin) throws IOException {
        if (!Set.of("points", "createPoint", "restorePoint", "export", "inspect", "install", "sensors", "storage", "scan", "updateDrivers", "inspectCab", "installCatalog").contains(operation)) throw new IOException("Operação inválida.");
        Path jobs = AppPaths.data("jobs");
        Files.createDirectories(jobs);
        Path job = Files.createTempDirectory(jobs, "job-");
        Path helper = job.resolve("windows-service.ps1");
        try (var stream = WindowsService.class.getResourceAsStream("/windows-service.ps1")) {
            if (stream == null) throw new IOException("Serviço do Windows não encontrado.");
            Files.copy(stream, helper);
        }
        var request = new LinkedHashMap<>(arguments); request.put("operation", operation);
        request.put("history", AppPaths.data("history.tsv").toString());
        Path input = job.resolve("request.txt"), output = job.resolve("result.txt");
        writeFields(input, request);
        String command = "& " + literal(helper.toString()) + " -RequestFile " + literal(input.toString()) + " -ResultFile " + literal(output.toString());
        if (admin) {
            String child = encoded(command);
            command = "$ErrorActionPreference='Stop'; try { $p=Start-Process -FilePath " + literal(powershell())
                    + " -Verb RunAs -WindowStyle Hidden -ArgumentList @('-NoLogo','-NoProfile','-NonInteractive','-ExecutionPolicy','Bypass','-EncodedCommand',"
                    + literal(child) + ") -Wait -PassThru; exit $p.ExitCode } catch { [Console]::Error.WriteLine($_.Exception.Message); exit 1223 }";
        }
        Process process = new ProcessBuilder(powershell(), "-NoLogo", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-EncodedCommand", encoded(command))
                .redirectErrorStream(true).redirectOutput(job.resolve("process.log").toFile()).start();
        try {
            // Operações com UAC não são interrompidas no meio: o resultado é aguardado até o Windows concluir.
            if (admin) process.waitFor();
            else if (!process.waitFor(operation.equals("scan")?900:operation.equals("inspectCab")?300:35, TimeUnit.SECONDS)) { process.destroyForcibly(); throw new IOException("O Windows não respondeu à consulta a tempo. Tente novamente e confira a conexão com a internet."); }
        } catch (InterruptedException e) { if (!admin) process.destroyForcibly(); Thread.currentThread().interrupt(); throw new IOException("Consulta interrompida.", e); }
        if (!Files.isRegularFile(output)) throw new IOException(admin ? "Operação não concluída. A autorização de administrador pode ter sido cancelada." : "Não foi possível consultar o Windows.");
        var fields = readFields(output);
        if (!"ok".equals(fields.get("status"))) throw new IOException(fields.getOrDefault("message", "O Windows não concluiu a operação.") + (fields.containsKey("safety") ? "\nBackup de segurança: " + fields.get("safety") : ""));
        if (operation.equals("sensors") || operation.equals("storage")) {
            Path resolved = job.toAbsolutePath().normalize();
            if (resolved.startsWith(jobs) && !resolved.equals(jobs) && resolved.getFileName().toString().startsWith("job-")) {
                try (var paths = Files.walk(resolved)) { for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path); }
                catch(IOException ignored) { }
            }
        }
        return new Result(fields, job);
    }

    static Map<String, String> readFields(Path file) throws IOException { return decodeFields(Files.readString(file, StandardCharsets.UTF_8)); }
    static Map<String, String> decodeFields(String contents) throws IOException {
        var values = new LinkedHashMap<String, String>();
        try {
            for (String line : contents.lines().toList()) {
                int pos = line.indexOf('='); if (pos < 1) continue;
                String key = line.substring(0, pos).replace("\uFEFF", "");
                if (values.putIfAbsent(key, new String(Base64.getDecoder().decode(line.substring(pos + 1)), StandardCharsets.UTF_8)) != null) throw new IOException("Metadados duplicados.");
            }
            return values;
        } catch (IllegalArgumentException e) { throw new IOException("Metadados inválidos.", e); }
    }
    static void writeFields(Path file, Map<String, String> values) throws IOException {
        StringBuilder content = new StringBuilder();
        values.forEach((k,v) -> content.append(k).append('=').append(Base64.getEncoder().encodeToString(v.getBytes(StandardCharsets.UTF_8))).append('\n'));
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }
}
