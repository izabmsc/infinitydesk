package br.com.infinitydesk;

import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;

/** Busca arquivos reais de fabricantes publicados no catalogo oficial Microsoft. */
final class MicrosoftCatalog {
    static final String ROOT="https://www.catalog.update.microsoft.com/";
    static final long MAX_DOWNLOAD=4L*1024*1024*1024;
    record Candidate(String id,String title,String products,String date,String size) { }
    record Payload(URI url,String name,String sha256,String sha1) { }
    record Downloaded(Path file,String sha256,String source,Candidate candidate) { }
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(25)).followRedirects(HttpClient.Redirect.NEVER).build();

    List<Candidate> search(String hardware) throws IOException,InterruptedException {
        for(String query:queries(hardware)) {
            String html=page(HttpRequest.newBuilder(URI.create(ROOT+"Search.aspx?q="+URLEncoder.encode(query,StandardCharsets.UTF_8))).GET());
            List<Candidate> found=parseSearch(html);
            if(!found.isEmpty()) return found;
        }
        return List.of();
    }
    static List<String> queries(String hardware) throws IOException {
        String exact=hardware.strip(); if(exact.isEmpty()||exact.length()>512||exact.chars().anyMatch(Character::isISOControl)) throw new IOException("Identificador de hardware inválido.");
        LinkedHashSet<String> queries=new LinkedHashSet<>(); queries.add(exact);
        queries.add(exact.replaceAll("(?i)&REV_[0-9A-F]+", ""));
        Matcher basic=Pattern.compile("(?i)^(USB\\\\VID_[0-9A-F]{4}&PID_[0-9A-F]{4}|PCI\\\\VEN_[0-9A-F]{4}&DEV_[0-9A-F]{4})").matcher(exact);
        if(basic.find()) queries.add(basic.group());
        return List.copyOf(queries);
    }
    private String page(HttpRequest.Builder request) throws IOException,InterruptedException {
        var response=http.send(request.timeout(Duration.ofSeconds(60)).header("User-Agent","InfinityDesk/0.4 (Windows driver manager)").header("Accept-Language","en-US,en;q=0.9").build(),HttpResponse.BodyHandlers.ofInputStream());
        try(var body=response.body()) {
            if(response.statusCode()!=200) throw new IOException("O catálogo respondeu HTTP "+response.statusCode()+".");
            byte[] data=body.readNBytes(2*1024*1024+1); if(data.length>2*1024*1024) throw new IOException("Resposta do catálogo muito grande.");
            return new String(data,StandardCharsets.UTF_8);
        }
    }
    List<Payload> resolve(String id) throws IOException,InterruptedException {
        id=UUID.fromString(id).toString();
        String json="[{\"size\":0,\"languages\":\"\",\"uidInfo\":\""+id+"\",\"updateID\":\""+id+"\"}]";
        String html=page(HttpRequest.newBuilder(URI.create(ROOT+"DownloadDialog.aspx")).header("Content-Type","application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString("updateIDs="+URLEncoder.encode(json,StandardCharsets.UTF_8))));
        return parseDownloads(html);
    }
    static List<Candidate> parseSearch(String html) throws IOException {
        List<Candidate> result=new ArrayList<>();
        Matcher rows=Pattern.compile("(?is)<tr\\b[^>]*\\bid=[\"']([a-f0-9-]{36})_R[0-9]+[\"'][^>]*>(.*?)</tr>").matcher(html);
        boolean recognizedRows=false;
        while(rows.find()) {
            recognizedRows=true;
            String id=rows.group(1),row=rows.group(2); Map<Integer,String> cells=new HashMap<>();
            Matcher data=Pattern.compile("(?is)<td\\b[^>]*\\bid=[\"']"+Pattern.quote(id)+"_C([0-9]+)_R[0-9]+[\"'][^>]*>(.*?)</td>").matcher(row);
            while(data.find()) cells.put(Integer.parseInt(data.group(1)),plain(data.group(2)));
            String title=cells.getOrDefault(1,"");
            if(title.isBlank()||!cells.getOrDefault(3,"").toLowerCase(Locale.ROOT).contains("driver")||title.toLowerCase(Locale.ROOT).matches(".*\\b(bios|firmware)\\b.*")) continue;
            Matcher size=Pattern.compile("(?is)<span[^>]*id=[\"']"+Pattern.quote(id)+"_size[\"'][^>]*>(.*?)</span>").matcher(row);
            result.add(new Candidate(UUID.fromString(id).toString(),title,cells.getOrDefault(2,""),cells.getOrDefault(4,""),size.find()?plain(size.group(1)):""));
        }
        if(result.isEmpty()&&!recognizedRows&&!html.toLowerCase(Locale.ROOT).contains("did not find")&&!html.toLowerCase(Locale.ROOT).contains("no results")) throw new IOException("O catálogo não retornou uma lista de drivers reconhecida.");
        result.sort(Comparator.comparing((Candidate c)->catalogDate(c.date())).reversed());
        return List.copyOf(result);
    }
    private static LocalDate catalogDate(String date) { try {return LocalDate.parse(date,DateTimeFormatter.ofPattern("M/d/uuuu"));}catch(Exception e){return LocalDate.MIN;} }
    static List<Payload> parseDownloads(String html) throws IOException {
        Map<Integer,Map<String,String>> files=new TreeMap<>();
        Matcher fields=Pattern.compile("downloadInformation\\[0]\\.files\\[([0-9]+)]\\.(url|fileName|sha256|digest)\\s*=\\s*'([^']*)'").matcher(html);
        while(fields.find()) files.computeIfAbsent(Integer.parseInt(fields.group(1)),k->new HashMap<>()).put(fields.group(2),js(fields.group(3)));
        List<Payload> result=new ArrayList<>();
        for(var entry:files.values()) {
            URI url=trusted(URI.create(entry.getOrDefault("url","")));
            String name=entry.getOrDefault("fileName",Path.of(url.getPath()).getFileName().toString());
            if(!name.matches("[A-Za-z0-9_.-]+\\.[cC][aA][bB]")) throw new IOException("O pacote não é um CAB de driver suportado.");
            String sha=entry.getOrDefault("sha256",""),sha1=entry.getOrDefault("digest","");
            if(sha.isBlank()&&sha1.isBlank()) throw new IOException("O catálogo não informou o hash do arquivo.");
            result.add(new Payload(url,name,sha,sha1));
        }
        if(result.isEmpty()) throw new IOException("O catálogo não forneceu um arquivo de driver para baixar.");
        if(result.size()!=1) throw new IOException("Este pacote usa múltiplos arquivos e ainda não pode ser processado com segurança pelo app.");
        return List.copyOf(result);
    }
    static URI trusted(URI uri) throws IOException {
        String host=uri.getHost()==null?"":uri.getHost().toLowerCase(Locale.ROOT);
        if(!host.endsWith(".download.windowsupdate.com")&&!host.equals("download.windowsupdate.com")) throw new IOException("Endereço de download fora do CDN oficial da Microsoft.");
        if(uri.getUserInfo()!=null||uri.getPort()!=-1||!List.of("https","http").contains(uri.getScheme())) throw new IOException("Endereço de download inválido.");
        if(uri.getScheme().equals("http")) uri=URI.create("https"+uri.toString().substring(4));
        return uri;
    }
    Downloaded download(Candidate candidate,Path directory) throws Exception {
        return download(candidate,resolve(candidate.id()).get(0),directory,MAX_DOWNLOAD);
    }
    Downloaded download(Candidate candidate,Payload payload,Path directory,long maxBytes) throws Exception {
        Files.createDirectories(directory);
        Path partial=Files.createTempFile(directory,"driver-",".part");
        try {
            URI uri=payload.url(); byte[] hash=null;
            for(int redirects=0;redirects<5;redirects++) {
                uri=trusted(uri); MessageDigest sha=digest("SHA-256"),sha1=digest("SHA-1"); long[] length={0};
                HttpResponse<Void> response;
                try(var out=Files.newOutputStream(partial,StandardOpenOption.TRUNCATE_EXISTING)) {
                    HttpResponse.BodyHandler<Void> handler=info -> {
                        if(info.statusCode()!=200) return HttpResponse.BodySubscribers.discarding();
                        long declared=info.headers().firstValueAsLong("content-length").orElse(0);
                        if(declared>maxBytes) throw new IllegalStateException("Pacote ultrapassa o limite desta verificação automática.");
                        return HttpResponse.BodySubscribers.ofByteArrayConsumer(bytes -> bytes.ifPresent(chunk -> {
                            length[0]+=chunk.length; if(length[0]>maxBytes) throw new IllegalStateException("Pacote ultrapassa o limite desta verificação automática.");
                            try { out.write(chunk);sha.update(chunk);sha1.update(chunk); } catch(IOException e) { throw new UncheckedIOException(e); }
                        }));
                    };
                    var future=http.sendAsync(HttpRequest.newBuilder(uri).timeout(Duration.ofMinutes(15)).header("User-Agent","InfinityDesk/0.4").GET().build(),handler);
                    try { response=future.get(15,TimeUnit.MINUTES); } catch(Exception e) { future.cancel(true);throw e; }
                }
                if(response.statusCode()>=300&&response.statusCode()<400) { uri=uri.resolve(response.headers().firstValue("location").orElseThrow(()->new IOException("Redirecionamento sem destino.")));continue; }
                if(response.statusCode()!=200||length[0]==0) throw new IOException("Falha no download: HTTP "+response.statusCode());
                hash=sha.digest();
                byte[] expected=Base64.getDecoder().decode(payload.sha256().isBlank()?payload.sha1():payload.sha256());
                if(!MessageDigest.isEqual(expected,payload.sha256().isBlank()?sha1.digest():hash)) throw new IOException("O hash do pacote baixado não corresponde ao catálogo.");
                break;
            }
            if(hash==null) throw new IOException("Redirecionamentos demais no download.");
            CabValidator.validate(partial);
            Path saved=directory.resolve(UUID.randomUUID()+"-"+payload.name());Files.move(partial,saved);
            return new Downloaded(saved,HexFormat.of().formatHex(hash),payload.url().toString(),candidate);
        } finally { Files.deleteIfExists(partial); }
    }
    private static MessageDigest digest(String algorithm) { try{return MessageDigest.getInstance(algorithm);}catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);} }
    static String plain(String html) { return html.replaceAll("(?s)<[^>]+>"," ").replace("&amp;","&").replace("&nbsp;"," ").replace("&quot;","\"").replace("&#39;","'").replaceAll("\\s+"," ").strip(); }
    private static String js(String s) {
        Matcher m=Pattern.compile("\\\\u([a-fA-F0-9]{4})").matcher(s);StringBuffer out=new StringBuffer();while(m.find())m.appendReplacement(out,Matcher.quoteReplacement(Character.toString((char)Integer.parseInt(m.group(1),16))));m.appendTail(out);
        return out.toString().replace("\\/","/").replace("\\\\","\\");
    }
}
