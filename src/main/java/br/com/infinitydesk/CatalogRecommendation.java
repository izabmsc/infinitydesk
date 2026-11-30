package br.com.infinitydesk;

import java.nio.file.Path;
import java.nio.file.Files;
import java.util.*;
import java.util.function.Consumer;

/** Never asks a person to choose an INF or an operating-system variant. */
final class CatalogRecommendation {
    record Match(WindowsService.Result inspection,int index) {
        String value(String field) { return inspection.get("package."+index+"."+field); }
    }
    record Outcome(Match match,String message) { }
    static Optional<Match> unique(List<Match> matches) {
        Map<String,Match> distinct=new LinkedHashMap<>();
        for(Match m:matches) {
            if(!Boolean.parseBoolean(m.value("compatible")) || !Set.of("install","update","reinstall").contains(m.value("action")) || m.value("fingerprint").isBlank()) continue;
            distinct.putIfAbsent(m.value("fingerprint"),m);
        }
        return distinct.size()==1?Optional.of(distinct.values().iterator().next()):Optional.empty();
    }
    static Outcome find(MicrosoftCatalog catalog,String hardware,String instance,Path downloads,Consumer<String> progress) throws Exception {
        var candidates=catalog.search(hardware);
        Set<String> seen=new HashSet<>(); List<Match> matches=new ArrayList<>();
        long remaining=512L*1024*1024; int checked=0,unresolved=0,position=0;
        for(var candidate:candidates) {
            if(checked>=8 || remaining<=0) { unresolved++;break; }
            position++;progress.accept("Conferindo resultados oficiais… "+position+"/"+candidates.size()+" • "+checked+" pacote(s) baixado(s)");
            try {
                var payload=catalog.resolve(candidate.id()).get(0);
                String identity=payload.sha256().isBlank()?"sha1:"+payload.sha1():"sha256:"+payload.sha256();
                if(!seen.add(identity)) continue;
                checked++;
                // Reserve the full per-file budget, even if a failed transfer used it.
                long allowance=Math.min(remaining,128L*1024*1024); remaining-=allowance;
                var file=catalog.download(candidate,payload,downloads.resolve(candidate.id()),allowance);
                remaining+=allowance-Files.size(file.file());
                ActivityLog.append("DOWNLOAD OFICIAL: "+file.file()+"; SHA-256 "+file.sha256());
                var result=WindowsService.run("inspectCab",Map.of("cab",file.file().toString(),"sha256",file.sha256(),"hardware",hardware,"instance",instance),false);
                for(int i=0;i<result.count();i++) matches.add(new Match(result,i));
            } catch(InterruptedException e) { throw e; }
            catch(Exception e) { unresolved++;ActivityLog.append("PACOTE NÃO RECOMENDADO: "+candidate.title()+"; "+e.getMessage()); }
        }
        var choice=unique(matches);
        if(choice.isPresent()) return new Outcome(choice.get(),"Hardware, Windows, arquitetura e assinatura verificados. Versão comparada com a instalada.");
        return new Outcome(null,"Não foi possível recomendar um único pacote com segurança. O app não encontrou uma substituição aprovada sem ambiguidade; nenhum driver foi instalado."
                +(unresolved>0?" A consulta teve pacotes não verificados ou atingiu o limite de download. Tente novamente mais tarde.":" O driver instalado pode já estar atualizado, ou os pacotes encontrados não servem para este dispositivo."));
    }
}
