package br.com.infinitydesk;

/** Entrada nativa: configura o cache antes de inicializar as bibliotecas JavaFX. */
public final class Launcher {
    public static void main(String[] args) {
        System.setProperty("java.net.useSystemProxies","true");
        System.setProperty("javafx.cachedir",AppPaths.data("native-cache").toString());
        javafx.application.Application.launch(InfinityDeskApp.class,args);
    }
}
