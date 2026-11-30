package br.com.infinitydesk;

import java.util.Locale;

/** Linguagem de produto a partir da classe do Windows e do componente identificado. */
record DriverCategory(String name,String title,String purpose) {
    static DriverCategory identify(String deviceClass,String deviceName,String hardware) {
        String c=deviceClass.toLowerCase(Locale.ROOT), n=deviceName.toLowerCase(Locale.ROOT), h=hardware.toUpperCase(Locale.ROOT);
        if(n.contains("pcie controller")||n.contains("pci express")||n.contains("pci-to-pci")||h.contains("CC_0604"))
            return new DriverCategory("Chipset / PCI Express","Controlador PCI Express"+vendor(n),"Ajuda o Windows a reconhecer e gerenciar as conexões PCI Express usadas por peças como a placa de vídeo. Não é um driver de desempenho do processador.");
        if(n.contains("adb interface")||n.contains("android adb"))
            return new DriverCategory("Conexão com celular","Conexão USB com Android"+vendor(n),"Permite a comunicação de ferramentas do computador com um celular Android por USB, por exemplo em desenvolvimento e assistência técnica.");
        if(c.equals("biometric")||n.contains("fingerprint")||n.contains("impressão digital"))
            return new DriverCategory("Biometria","Leitor de impressão digital"+vendor(n),"Faz o Windows reconhecer o leitor de impressão digital, usado em recursos como o Windows Hello.");
        if(c.equals("display")||n.contains("iris")||n.contains("geforce")||n.contains("radeon")||n.contains("uhd graphics"))
            return new DriverCategory("Vídeo",deviceName,"Controla a imagem e os recursos gráficos da placa de vídeo integrada ou dedicada.");
        if(c.equals("camera")||c.equals("image")||n.contains("webcam")||n.contains("camera"))
            return new DriverCategory("Câmera",deviceName,"Permite usar a câmera em chamadas, gravações e outros aplicativos.");
        if(c.equals("media")||c.equals("audioendpoint")||n.contains("audio")||n.contains("sound")||h.startsWith("HDAUDIO\\"))
            return new DriverCategory("Áudio",deviceName,"Permite o funcionamento de som, alto-falantes, fones ou microfone associados a este componente.");
        if(c.equals("bluetooth")||n.contains("bluetooth"))
            return new DriverCategory("Bluetooth",deviceName,"Permite conectar periféricos Bluetooth, como fones, mouse e teclado.");
        if(c.equals("net")||n.contains("ethernet")||n.contains("wi-fi")||n.contains("wireless"))
            return new DriverCategory("Rede",deviceName,"Permite a comunicação pela rede com fio ou sem fio associada a este adaptador.");
        if(c.equals("keyboard")) return new DriverCategory("Teclado",deviceName,"Permite ao Windows receber os comandos do teclado.");
        if(c.equals("mouse")) return new DriverCategory("Mouse / apontador",deviceName,"Permite usar o mouse, touchpad ou outro dispositivo apontador.");
        if(c.equals("hidclass")) return new DriverCategory("Controles de periféricos",deviceName,"Permite o funcionamento de botões e controles de um periférico, como os controles físicos de um headset.");
        if(c.equals("usb")||n.contains("usb hub")||n.contains("usb controller")) return new DriverCategory("USB",deviceName,"Gerencia a comunicação pelas portas e conexões USB do computador.");
        if(c.equals("scsiadapter")||c.equals("hdc")||c.equals("diskdrive")||n.contains("nvme")||n.contains("sata controller")) return new DriverCategory("Armazenamento",deviceName,"Permite que o Windows se comunique com o SSD, HD ou controlador de armazenamento.");
        if(c.equals("printer")||c.equals("printqueue")) return new DriverCategory("Impressora",deviceName,"Permite enviar trabalhos para a impressora e usar seus recursos no Windows.");
        if(c.equals("monitor")) return new DriverCategory("Monitor",deviceName,"Ajuda o Windows a reconhecer a tela e suas características, como resoluções suportadas.");
        if(c.equals("battery")) return new DriverCategory("Bateria e energia",deviceName,"Integra ao Windows as informações da bateria e da alimentação do computador.");
        if(c.equals("processor")) return new DriverCategory("Processador",deviceName,"Permite ao Windows reconhecer o processador e seus recursos de gerenciamento.");
        if(c.equals("system")||n.contains("chipset")||n.contains("gaussian mixture")) return new DriverCategory("Chipset / sistema",n.contains("gaussian mixture")?"Componente do chipset Intel":deviceName,"Permite que o Windows reconheça e se comunique com componentes internos do chipset e da placa-mãe.");
        if(c.equals("ports")) return new DriverCategory("Portas de comunicação",deviceName,"Permite a comunicação por uma porta do computador, como uma porta serial.");
        if(c.equals("securitydevices")) return new DriverCategory("Segurança",deviceName,"Integra ao Windows um componente de segurança identificado neste computador.");
        return new DriverCategory("Categoria não identificada",deviceName,"O Windows não forneceu dados suficientes para explicar a função deste componente com confiança. A compatibilidade precisa ser validada antes de qualquer instalação.");
    }
    private static String vendor(String name) {
        if(name.contains("intel"))return " — Intel";if(name.contains("goodix"))return " — Goodix";if(name.contains("asus"))return " — ASUS";if(name.contains("amd"))return " — AMD";return "";
    }
}
