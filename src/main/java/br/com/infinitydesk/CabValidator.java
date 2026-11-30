package br.com.infinitydesk;

import java.io.*;
import java.nio.*;
import java.nio.charset.*;
import java.nio.file.*;
import java.util.*;

/** Confere a tabela de arquivos MS-CAB antes de entregar o pacote ao expand.exe. */
final class CabValidator {
    static void validate(Path file) throws IOException {
        try(var in=new RandomAccessFile(file.toFile(),"r")) {
            byte[] head=new byte[36]; in.readFully(head); ByteBuffer h=ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN);
            if(h.getInt(0)!=0x4643534d) throw new IOException("O download não é um arquivo CAB.");
            long size=Integer.toUnsignedLong(h.getInt(8)),offset=Integer.toUnsignedLong(h.getInt(16));
            int folders=Short.toUnsignedInt(h.getShort(26)),count=Short.toUnsignedInt(h.getShort(28)),flags=Short.toUnsignedInt(h.getShort(30));
            if(size>in.length()||offset<36||offset>=size||count==0||count>30000||folders==0||(flags&3)!=0) throw new IOException("Estrutura CAB inválida ou pacote dividido não suportado.");
            in.seek(offset); Set<String> names=new HashSet<>(); long total=0;
            for(int i=0;i<count;i++) {
                byte[] record=new byte[16];in.readFully(record);ByteBuffer r=ByteBuffer.wrap(record).order(ByteOrder.LITTLE_ENDIAN);
                total+=Integer.toUnsignedLong(r.getInt(0));int folder=Short.toUnsignedInt(r.getShort(8));
                if(folder>=folders||total>8L*1024*1024*1024) throw new IOException("Pacote CAB excede os limites de extração.");
                var name=new ByteArrayOutputStream();int b;
                while((b=in.read())>0) { if(name.size()>=2048) throw new IOException("Nome de arquivo muito grande no CAB.");name.write(b); }
                if(b<0) throw new EOFException("Tabela de arquivos CAB incompleta.");
                String path=name.toString((r.getShort(14)&0x80)!=0?StandardCharsets.UTF_8:Charset.forName("windows-1252")).replace('\\','/');
                if(path.isBlank()||path.startsWith("/")||path.contains(":")||path.chars().anyMatch(Character::isISOControl)) throw new IOException("Caminho inseguro no CAB.");
                for(String part:path.split("/",-1)) if(part.isEmpty()||part.equals("..")||part.equals(".")||part.endsWith(".")||part.endsWith(" ")||part.matches("(?i)(con|prn|aux|nul|com[1-9]|lpt[1-9])(\\..*)?")) throw new IOException("Caminho inseguro no CAB.");
                if(!names.add(path.toLowerCase(Locale.ROOT))) throw new IOException("Arquivos duplicados no CAB.");
                if(in.getFilePointer()>size) throw new IOException("Tabela de arquivos fora do CAB.");
            }
        }
    }
}
