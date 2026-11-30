package br.com.infinitydesk;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

final class ActivityLog {
    private static final Path FILE = AppPaths.data("history.tsv");
    static List<String> read() throws IOException {
        if (!Files.exists(FILE)) return List.of();
        var records = new ArrayList<String>();
        try (var lines = Files.lines(FILE, StandardCharsets.UTF_8)) {
            lines.forEach(line -> {
                String[] parts = line.split("\t", 2);
                if (parts.length != 2) return;
                try { records.add(format(OffsetDateTime.parse(parts[0]), new String(Base64.getDecoder().decode(parts[1]), StandardCharsets.UTF_8))); }
                catch (RuntimeException ignored) { }
            });
        }
        Collections.reverse(records); return records;
    }
    static synchronized String append(String message) throws IOException {
        var now = OffsetDateTime.now(); Files.createDirectories(FILE.getParent());
        Files.writeString(FILE, now + "\t" + Base64.getEncoder().encodeToString(message.getBytes(StandardCharsets.UTF_8)) + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        return format(now, message);
    }
    static String format(OffsetDateTime time, String message) { return time.format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss")) + "  •  " + message; }
}
