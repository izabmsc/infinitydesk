package br.com.infinitydesk;

import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.zip.*;

/** .pkgid v1: contêiner ZIP documentado, com manifesto e hashes. Não é criptografia. */
final class BackupArchive {
    static final long MAX_BYTES = 12L * 1024 * 1024 * 1024;
    static final int MAX_FILES = 50_000;
    record Validated(Path folder, Map<String,String> manifest) { }

    static Validated open(Path archive, Path importsRoot) throws IOException {
        Files.createDirectories(importsRoot);
        Path destination = Files.createTempDirectory(importsRoot.toAbsolutePath().normalize(), "pkgid-");
        try (ZipFile zip = new ZipFile(archive.toFile())) {
            ZipEntry metadata = zip.getEntry("manifest.idesk");
            if (metadata == null) throw new IOException("Este arquivo não é um backup InfinityDesk.");
            String manifestText;
            try (var in = zip.getInputStream(metadata)) {
                byte[] content = in.readNBytes(4 * 1024 * 1024 + 1);
                if (content.length > 4 * 1024 * 1024) throw new IOException("Manifesto de backup muito grande.");
                manifestText = new String(content, java.nio.charset.StandardCharsets.UTF_8);
            }
            Map<String,String> manifest = WindowsService.decodeFields(manifestText);
            if (!"InfinityDesk".equals(manifest.get("format")) || !"1".equals(manifest.get("version"))) throw new IOException("Versão de backup não suportada.");
            int fileCount = integer(manifest, "fileCount", MAX_FILES);
            int packageCount = integer(manifest, "count", 10_000);
            if ((fileCount == 0) != (packageCount == 0)) throw new IOException("Inventário de backup inconsistente.");
            var expected = new HashMap<String,String>();
            for (int i=0; i<fileCount; i++) {
                String name = safeName(manifest.get("file."+i+".path"));
                if (!name.startsWith("drivers/")) throw new IOException("Arquivo fora da área de drivers.");
                String hash = manifest.getOrDefault("file."+i+".sha256", "");
                if (!hash.matches("[a-fA-F0-9]{64}") || expected.putIfAbsent(name.toLowerCase(Locale.ROOT), hash) != null) throw new IOException("Manifesto de arquivos inválido.");
            }
            var packages = new HashSet<String>();
            for (int i=0; i<packageCount; i++) {
                String id = manifest.getOrDefault("package."+i+".id", "");
                String inf = safeName(manifest.get("package."+i+".inf"));
                if (!id.matches("oem[0-9]+\\.inf") || !packages.add(id) || !inf.startsWith("drivers/"+id+"/") || !inf.toLowerCase(Locale.ROOT).endsWith(".inf") || !expected.containsKey(inf.toLowerCase(Locale.ROOT))) throw new IOException("Referência de pacote inválida.");
            }
            var seen = new HashSet<String>();
            long totalBytes = 0;
            int entries = 0;
            var iterator = zip.entries();
            while (iterator.hasMoreElements()) {
                ZipEntry entry = iterator.nextElement();
                if (++entries > MAX_FILES + 10_000) throw new IOException("O backup contém entradas demais.");
                String name = safeName(entry.getName());
                String key = name.toLowerCase(Locale.ROOT);
                if (!seen.add(key)) throw new IOException("O backup contém caminhos duplicados.");
                if (entry.isDirectory()) continue;
                if (name.equals("manifest.idesk")) continue;
                if (!expected.containsKey(key)) throw new IOException("Arquivo não declarado no manifesto: " + name);
                Path file = destination.resolve(name).normalize();
                if (!file.startsWith(destination)) throw new IOException("Caminho de backup inválido.");
                Files.createDirectories(file.getParent());
                MessageDigest digest = sha256();
                try (var input = zip.getInputStream(entry); var out = Files.newOutputStream(file, StandardOpenOption.CREATE_NEW)) {
                    byte[] buffer = new byte[64*1024]; int read;
                    while ((read = input.read(buffer)) != -1) {
                        totalBytes += read;
                        if (totalBytes > MAX_BYTES) throw new IOException("O backup excede o limite de 12 GB descompactados.");
                        out.write(buffer, 0, read); digest.update(buffer, 0, read);
                    }
                }
                if (!HexFormat.of().formatHex(digest.digest()).equalsIgnoreCase(expected.get(key))) throw new IOException("A integridade do backup falhou: " + name);
            }
            if (!seen.containsAll(expected.keySet())) throw new IOException("Há arquivos ausentes no backup.");
            WindowsService.writeFields(destination.resolve("manifest.idesk"), manifest);
            return new Validated(destination, Map.copyOf(manifest));
        } catch (IOException | RuntimeException error) {
            removeOwnedFolder(destination, importsRoot);
            if (error instanceof IOException io) throw io;
            throw new IOException("Backup inválido.", error);
        }
    }

    private static String safeName(String name) throws IOException {
        if (name == null || name.isBlank()) throw new IOException("Caminho vazio no backup.");
        name = name.replace('\\','/');
        if (name.startsWith("/") || name.contains(":") || name.contains("\0")) throw new IOException("Caminho absoluto no backup.");
        for (String part : name.split("/")) {
            if (part.equals(".") || part.equals("..") || part.isEmpty() || part.endsWith(".") || part.endsWith(" ") || part.matches("(?i)(con|prn|aux|nul|com[1-9]|lpt[1-9])(\\..*)?")) throw new IOException("Caminho inseguro no backup.");
        }
        return name;
    }
    private static int integer(Map<String,String> manifest, String key, int max) throws IOException {
        try { int value = Integer.parseInt(manifest.getOrDefault(key, "-1")); if (value < 0 || value > max) throw new NumberFormatException(); return value; }
        catch(NumberFormatException error) { throw new IOException("Contagem inválida no manifesto."); }
    }
    private static MessageDigest sha256() { try { return MessageDigest.getInstance("SHA-256"); } catch(NoSuchAlgorithmException e) { throw new IllegalStateException(e); } }
    static void removeOwnedFolder(Path folder, Path ownedRoot) throws IOException {
        Path root = ownedRoot.toAbsolutePath().normalize(), target = folder.toAbsolutePath().normalize();
        // Só remove subpastas temporárias pertencentes ao aplicativo; nunca o arquivo escolhido pelo usuário.
        if (target.equals(root) || !target.startsWith(root) || !target.getFileName().toString().startsWith("pkgid-")) throw new IOException("Pasta fora da área temporária.");
        if (Files.exists(target)) try (var paths = Files.walk(target)) { for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path); }
    }
}
