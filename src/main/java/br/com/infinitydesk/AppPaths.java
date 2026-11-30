package br.com.infinitydesk;

import java.nio.file.*;

/** Dados portáteis ao lado do executável; .runtime no ambiente de desenvolvimento. */
final class AppPaths {
    static Path data(String... parts) {
        String configured=System.getProperty("infinitydesk.data");
        Path root;
        if(configured!=null && !configured.isBlank()) root=Path.of(configured);
        else {
            String executable=System.getProperty("jpackage.app-path");
            root=executable==null?Path.of(".runtime"):Path.of(executable).toAbsolutePath().getParent().resolve("data");
        }
        for(String part:parts) root=root.resolve(part);
        return root.toAbsolutePath().normalize();
    }
}
