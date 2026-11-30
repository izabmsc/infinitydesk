package br.com.infinitydesk;

import javafx.animation.PauseTransition;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.effect.ColorAdjust;
import javafx.scene.layout.*;
import javafx.scene.shape.SVGPath;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.util.Duration;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.ArrayList;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Gerenciador de drivers: inventário real, Windows Update e operações locais. */
public final class InfinityDeskApp extends Application {
    private final ObservableList<Driver> drivers = FXCollections.observableArrayList();
    private final FilteredList<Driver> filtered = new FilteredList<>(drivers);
    private final VBox content = new VBox(22);
    private final Label selection = new Label("Nenhum driver selecionado");
    private final Label scanStatus = new Label("Clique em Analisar computador para consultar o Windows Update.");
    private final Label toast = new Label();
    private final Button install = button("Instalar selecionados", "primary");
    private final Button scan = button("Analisar computador", "primary");
    private final ProgressIndicator progress = new ProgressIndicator();
    private final TextField search = new TextField();
    private final ComboBox<String> filter = new ComboBox<>();
    private final CheckBox selectAll = new CheckBox("Selecionar visíveis");
    private final ListView<String> history = new ListView<>();
    private final Label total = new Label("—"), missing = new Label("—"), updates = new Label("—");
    private final VBox rows = new VBox(10);
    private final ListView<Driver> driverList=new ListView<>(filtered);
    private final List<VBox> statCards=new ArrayList<>();
    private final VBox actionDock = new VBox();
    private final List<Button> navButtons = new java.util.ArrayList<>();
    private Stage stage;
    private BorderPane root;
    private ImageView brandLogo;
    private boolean darkMode;
    private DeviceInfo device = DeviceInfo.fallback();
    private final Label computerName = label(device.name(), "device-name");
    private final Label computerBrand = wrap(device.brand(), "spec-value");
    private final Label computerCpu = wrap(device.cpu(), "spec-value");
    private final Label computerRam = wrap(device.ram(), "spec-value");
    private final Label computerGpu = wrap(device.gpu(), "spec-value");
    private final Label deviceStatus = label("Lendo informações do Windows…", "device-status");
    private final Path preferencesFile = AppPaths.data("preferences.properties");
    private final Button cancelScan = button("Cancelar análise", "secondary");
    private Future<?> scanTask;
    private int scanEpoch;
    private boolean analyzed;
    private final MicrosoftCatalog catalog=new MicrosoftCatalog();
    private boolean busy, syncing;
    private boolean nativeBusy, pointsLoaded;
    private final List<Button> backupControls = new ArrayList<>();
    private final VBox restoreRows = new VBox(10), storageRows = new VBox(12);
    private final StackPane hardwareIcon = new StackPane();
    private final Label nativeStatus = wrap("As operações de alteração solicitam permissão de administrador.", "muted");
    private final Label pointStatus = wrap("Consultando pontos de restauração…", "muted");
    private final Label cpuUsage = label("—", "metric-value"), ramUsage = label("—", "metric-value"), gpuUsage = label("—", "metric-value");
    private final Label cpuTemperature = label("Indisponível", "metric-value"), gpuTemperature = label("Indisponível", "metric-value");
    private final Label ramDetails = label("Memória física em uso", "muted"), monitorStatus = label("Atualizando…", "muted");
    private final ProgressBar cpuBar = new ProgressBar(0), ramBar = new ProgressBar(0), gpuBar = new ProgressBar(0);
    private final ScheduledExecutorService monitoring = Executors.newScheduledThreadPool(3, r -> { Thread t = new Thread(r, "infinitydesk-monitor"); t.setDaemon(true); return t; });
    private final ExecutorService operations = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "infinitydesk-windows"); t.setDaemon(true); return t; });

    @Override public void start(Stage stage) {
        this.stage = stage;
        reloadHistory();
        log("SESSÃO: InfinityDesk iniciado. Inventário e atualizações de drivers conectados ao Windows.");
        root = new BorderPane();
        root.getStyleClass().add("root-shell");
        root.setLeft(sidebar());
        VBox main = new VBox(0, topbar());
        content.setPadding(new Insets(30, 36, 30, 36));
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        scroll.getStyleClass().add("main-scroll");
        VBox.setVgrow(scroll, Priority.ALWAYS);
        toast.getStyleClass().add("toast");
        toast.setWrapText(true);
        toast.setMaxWidth(Double.MAX_VALUE);
        toast.setVisible(false); toast.setManaged(false);
        VBox.setMargin(toast, new Insets(0, 36, 18, 36));
        actionDock.setPadding(new Insets(12, 36, 16, 36));
        main.getChildren().addAll(scroll, actionDock, toast);
        root.setCenter(main);
        Scene scene = new Scene(root, 1260, 850);
        scene.getStylesheets().add(getClass().getResource("/styles.css").toExternalForm());
        applyTheme(readTheme(), false);
        stage.setTitle("InfinityDesk • Gerenciador de drivers");
        stage.setMinWidth(1050); stage.setMinHeight(740);
        stage.setScene(scene);
        stage.setOnCloseRequest(e -> { if (nativeBusy) { e.consume(); notifyUser("Aguarde a operação do Windows terminar antes de fechar o InfinityDesk."); } });
        var logo = getClass().getResource("/branding/infinitydesk-logo.png");
        if (logo != null) stage.getIcons().add(new Image(logo.toExternalForm()));
        filter.getItems().addAll("Todos os drivers", "Ausentes", "Atualizações");
        filter.getSelectionModel().selectFirst();
        filter.setOnAction(e -> applyFilter());
        search.setPromptText("Buscar dispositivo ou fabricante");
        search.textProperty().addListener((o, a, b) -> applyFilter());
        selectAll.setOnAction(e -> {
            boolean checked = selectAll.isSelected();
            var targets=new java.util.HashSet<String>();
            if (!syncing) filtered.forEach(d -> { if(d.installable()) d.selected.set(checked && targets.add(d.target)); });
            updateSelection();
        });
        scan.setOnAction(e -> scan());
        install.setOnAction(e -> installWindowsUpdates());
        cancelScan.setOnAction(e -> cancelAnalysis()); cancelScan.setVisible(false); cancelScan.setManaged(false);
        progress.setPrefSize(20, 20); progress.setVisible(false); progress.setManaged(false);
        showPage(0);
        stage.show();
        loadDeviceInfo();
        startMonitoring();
        if(getParameters()!=null && getParameters().getRaw().contains("--self-test")) {
            PauseTransition check=new PauseTransition(Duration.seconds(4));
            check.setOnFinished(e -> {
                try { root.applyCss(); root.layout(); stage.getScene().snapshot(null); Files.writeString(AppPaths.data("launcher-check.txt"),"startup=ok\njava="+System.getProperty("java.version")+"\njavafx="+System.getProperty("javafx.version")+"\n"); }
                catch(Exception error) { try { Files.writeString(AppPaths.data("launcher-check.txt"),"startup=error\n"+error); } catch(IOException ignored) { } }
                stage.close(); Platform.exit();
            }); check.play();
        }
    }

    private VBox sidebar() {
        VBox side = new VBox(10);
        side.getStyleClass().add("sidebar"); side.setPrefWidth(228);
        var logoUrl = getClass().getResource("/branding/infinitydesk-logo.png");
        if (logoUrl != null) {
            brandLogo = new ImageView(new Image(logoUrl.toExternalForm()));
            brandLogo.setFitWidth(186); brandLogo.setPreserveRatio(true);
            StackPane brand = new StackPane(brandLogo); brand.getStyleClass().add("brand");
            side.getChildren().add(brand);
        } else side.getChildren().add(label("infinitydesk", "brand-text"));
        String[] names = {"◈   Meus drivers", "▣   Backup e restauração", "◷   Histórico", "⚙   Preferências"};
        for (int i = 0; i < names.length; i++) {
            final int page = i;
            Button nav = button(names[i], "nav-button"); nav.setMaxWidth(Double.MAX_VALUE);
            nav.setOnAction(e -> showPage(page)); navButtons.add(nav); side.getChildren().add(nav);
        }
        Region spacer = new Region(); VBox.setVgrow(spacer, Priority.ALWAYS);
        VBox tip = new VBox(10, label("Seu PC, em boas mãos.", "side-title"),
                wrap("Drivers sob seu controle. Você escolhe o que instalar.", "side-text"));
        tip.getStyleClass().add("side-tip");
        side.getChildren().addAll(spacer, tip, label("v0.5.0  •  Windows", "side-version"));
        return side;
    }

    private HBox topbar() {
        HBox bar = new HBox(12, label("GERENCIADOR DE DRIVERS", "eyebrow"));
        bar.setAlignment(Pos.CENTER_LEFT); bar.getStyleClass().add("topbar");
        Region gap = new Region(); HBox.setHgrow(gap, Priority.ALWAYS);
        bar.getChildren().addAll(gap, label("●  WINDOWS UPDATE", "live-badge"), label("Windows  •  Local", "muted"));
        return bar;
    }

    private void showPage(int page) {
        for (int i = 0; i < navButtons.size(); i++) {
            navButtons.get(i).getStyleClass().remove("nav-active");
            if (page == i) navButtons.get(i).getStyleClass().add("nav-active");
        }
        content.getChildren().clear();
        actionDock.setVisible(page == 0); actionDock.setManaged(page == 0);
        switch (page) {
            case 0 -> driversPage();
            case 1 -> backupPage();
            case 2 -> historyPage();
            default -> preferencesPage();
        }
    }

    private void driversPage() {
        HBox heading = new HBox(16, new VBox(6, label("MEUS DRIVERS", "eyebrow"),
                wrap("Seu dispositivo, em detalhes.", "subtitle")));
        Region gap = new Region(); HBox.setHgrow(gap, Priority.ALWAYS);
        heading.getChildren().addAll(gap, progress, cancelScan, scan); heading.setAlignment(Pos.CENTER_LEFT);
        statCards.clear();
        HBox stats = new HBox(16, stat("DISPOSITIVOS ANALISADOS", total, "Inventário detectado no Windows", "blue"),
                stat("DRIVERS AUSENTES", missing, "Prioridade para o seu computador", "orange"),
                stat("ATUALIZAÇÕES DISPONÍVEIS", updates, "Você decide quando instalar", "green"));
        stats.getChildren().forEach(n -> HBox.setHgrow(n, Priority.ALWAYS));
        for(int i=0;i<stats.getChildren().size();i++) {
            int index=i; VBox c=(VBox)stats.getChildren().get(i);statCards.add(c);
            c.getStyleClass().add("stat-filter");c.setFocusTraversable(true);c.setAccessibleRole(javafx.scene.AccessibleRole.BUTTON);
            c.setAccessibleText(new String[]{"Mostrar todos os dispositivos","Mostrar drivers ausentes","Mostrar atualizações disponíveis"}[i]);
            c.setOnMouseClicked(e -> chooseFilter(index));
            c.setOnKeyPressed(e -> {if(e.getCode()==javafx.scene.input.KeyCode.ENTER || e.getCode()==javafx.scene.input.KeyCode.SPACE) {chooseFilter(index);e.consume();}});
        }
        driverList.setCellFactory(view -> new ListCell<>() {
            @Override protected void updateItem(Driver d,boolean empty) {super.updateItem(d,empty);setText(null);setGraphic(empty||d==null?null:driverRow(d));}
        });
        driverList.getStyleClass().add("driver-list");driverList.setPrefHeight(530);
        VBox protection = card(new HBox(14, label("✓", "shield"), new VBox(6,
                label("Proteção antes de cada atualização", "card-title"),
                wrap("Backup dos drivers atuais e novo ponto de restauração são exigidos antes de instalar.", "muted"))));
        protection.getStyleClass().add("protection-card");
        HBox toolbar = new HBox(14, label("Seus drivers", "section-title"));
        Region space = new Region(); HBox.setHgrow(space, Priority.ALWAYS);
        search.setPrefWidth(270);
        toolbar.getChildren().addAll(space, search, filter); toolbar.setAlignment(Pos.CENTER_LEFT);
        HBox listHeader = new HBox(16, selectAll, scanStatus); listHeader.setAlignment(Pos.CENTER_LEFT);
        scanStatus.getStyleClass().add("muted"); scanStatus.setWrapText(true);
        VBox list = card(toolbar, listHeader, rows);
        HBox footer = new HBox(16, new VBox(6, selection, label("Somente os itens marcados entram na instalação.", "muted")));
        Region fill = new Region(); HBox.setHgrow(fill, Priority.ALWAYS);
        footer.getChildren().addAll(fill, install); footer.setAlignment(Pos.CENTER_LEFT);
        footer.getStyleClass().add("install-footer");
        actionDock.getChildren().setAll(footer);
        content.getChildren().addAll(heading, devicePanel(), stats, list, protection, performancePanel(), storagePanel(),
                wrap("O InfinityDesk identifica o dispositivo e verifica os pacotes oficiais. Você só decide se quer instalar uma opção aprovada.", "footnote"));
        applyFilter();
    }

    private VBox devicePanel() {
        hardwareIcon.getStyleClass().setAll("hardware-icon"); updateHardwareIcon();
        VBox identity = new VBox(5, label("ESTE DISPOSITIVO", "eyebrow"), computerName);
        identity.setMinWidth(0); HBox.setHgrow(identity, Priority.ALWAYS);
        computerName.setWrapText(true); computerName.setMaxWidth(Double.MAX_VALUE);
        HBox top = new HBox(16, hardwareIcon, identity, deviceStatus); top.setAlignment(Pos.CENTER_LEFT);
        GridPane specs = new GridPane(); specs.setHgap(26); specs.setVgap(18);
        ColumnConstraints left = new ColumnConstraints(); left.setPercentWidth(50); left.setHgrow(Priority.ALWAYS);
        ColumnConstraints right = new ColumnConstraints(); right.setPercentWidth(50); right.setHgrow(Priority.ALWAYS);
        specs.getColumnConstraints().addAll(left, right);
        specs.add(spec("MARCA / MODELO", computerBrand), 0, 0);
        specs.add(spec("PROCESSADOR", computerCpu), 1, 0);
        specs.add(spec("MEMÓRIA RAM", computerRam), 0, 1);
        specs.add(spec("PLACA DE VÍDEO · DEDICADA OU INTEGRADA", computerGpu), 1, 1);
        VBox panel = card(top, specs); panel.getStyleClass().add("device-panel"); return panel;
    }

    private VBox spec(String title, Label value) {
        VBox box = new VBox(6, label(title, "spec-caption"), value); box.setMinWidth(0); return box;
    }

    private void loadDeviceInfo() {
        Thread worker = new Thread(() -> {
            DeviceInfo detected = DeviceInfo.read();
            Platform.runLater(() -> {
                device = detected;
                computerName.setText(device.name()); computerBrand.setText(device.brand());
                computerCpu.setText(device.cpu()); computerRam.setText(device.ram()); computerGpu.setText(device.gpu());
                deviceStatus.setText(device.complete() ? "●  Informações do Windows" : "●  Informações parciais");
                updateHardwareIcon();
                log("CONSULTA: especificações locais do computador carregadas" + (device.complete() ? "." : " parcialmente."));
            });
        }, "infinitydesk-device-info");
        worker.setDaemon(true); worker.start();
    }

    private void updateHardwareIcon() {
        SVGPath outline = new SVGPath();
        outline.setContent(device.laptop()
                ? "M5 4 H23 V17 H5 Z M2 20 L5 17 H23 L26 20 Z M11 20 H17"
                : "M2 3 H26 V19 H2 Z M14 19 V24 M8 25 H20");
        outline.getStyleClass().add("hardware-outline");
        hardwareIcon.getChildren().setAll(outline);
        hardwareIcon.setAccessibleText(device.laptop() ? "Notebook" : "Computador de mesa");
    }

    private VBox performancePanel() {
        HBox title = new HBox(12, label("Desempenho em tempo real", "section-title"));
        Region spacer = new Region(); HBox.setHgrow(spacer, Priority.ALWAYS); title.getChildren().addAll(spacer, monitorStatus);
        HBox meters = new HBox(12, meter("USO DE CPU", cpuUsage, cpuBar, label("Processador", "muted")),
                meter("USO DE RAM", ramUsage, ramBar, ramDetails), meter("USO DE GPU", gpuUsage, gpuBar, label("Motor mais ocupado", "muted")),
                meter("TEMPERATURA CPU", cpuTemperature, null, label("Sensor do processador", "muted")),
                meter("TEMPERATURA GPU", gpuTemperature, null, label("Sensor gráfico", "muted")));
        meters.getChildren().forEach(n -> HBox.setHgrow(n, Priority.ALWAYS));
        return card(title, meters, wrap("CPU e RAM são atualizadas a cada 3 segundos. GPU e sensores são consultados em segundo plano. Temperaturas dependem de sensores expostos pelo equipamento.", "footnote"));
    }

    private VBox meter(String title, Label value, ProgressBar bar, Label detail) {
        value.setWrapText(true); value.setMinWidth(0); detail.setWrapText(true);
        VBox box = new VBox(10, wrap(title, "spec-caption"), value);
        if (bar != null) { bar.setMaxWidth(Double.MAX_VALUE); box.getChildren().add(bar); }
        box.getChildren().add(detail); box.setMinWidth(0); box.setPrefWidth(160); box.setMaxWidth(Double.MAX_VALUE); box.getStyleClass().add("metric"); return box;
    }

    private VBox storagePanel() { return card(label("Armazenamento disponível", "section-title"), storageRows); }

    private void startMonitoring() {
        PerformanceMonitor monitor = new PerformanceMonitor();
        monitoring.scheduleWithFixedDelay(() -> {
            try {
                var sample = monitor.read();
                Platform.runLater(() -> {
                    cpuUsage.setText(sample.cpu() < 0 ? "Indisponível" : percent(sample.cpu())); cpuBar.setProgress(Math.max(0, sample.cpu()));
                    double ram = sample.memoryTotal() == 0 ? 0 : (double)sample.memoryUsed()/sample.memoryTotal();
                    ramUsage.setText(percent(ram)); ramBar.setProgress(ram);
                    ramDetails.setText(gib(sample.memoryUsed()) + " / " + gib(sample.memoryTotal()));
                    monitorStatus.setText("●  " + LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")));
                });
            } catch (RuntimeException ignored) { Platform.runLater(() -> monitorStatus.setText("Leitura indisponível")); }
        }, 0, 3, TimeUnit.SECONDS);
        storageRows.getChildren().setAll(label("Consultando unidades locais…", "muted"));
        monitoring.scheduleWithFixedDelay(() -> {
            try {
                var volumes=WindowsService.run("storage",Map.of(),false);
                Platform.runLater(() -> {
                    storageRows.getChildren().clear();
                    for(int i=0;i<volumes.count();i++) {
                        String prefix="volume."+i+"."; long total=Long.parseLong(volumes.get(prefix+"total")), free=Long.parseLong(volumes.get(prefix+"free"));
                        Label name=label(volumes.get(prefix+"name"),"card-title"); Region space=new Region(); HBox.setHgrow(space,Priority.ALWAYS);
                        HBox heading=new HBox(name,space,label(gib(free)+" livres de "+gib(total),"muted"));
                        ProgressBar bar=new ProgressBar(total==0?0:1-(double)free/total); bar.setMaxWidth(Double.MAX_VALUE);
                        storageRows.getChildren().add(new VBox(8,heading,bar));
                    }
                    if(volumes.count()==0) storageRows.getChildren().add(label("Nenhuma unidade local disponível para leitura.","muted"));
                });
            } catch(IOException error) { Platform.runLater(() -> storageRows.getChildren().setAll(label("Leitura das unidades locais indisponível.","muted"))); }
        },0,15,TimeUnit.SECONDS);
        monitoring.scheduleWithFixedDelay(() -> {
            try {
                var result = WindowsService.run("sensors", Map.of(), false);
                Platform.runLater(() -> {
                    double gpu = number(result.get("gpu"));
                    gpuUsage.setText(Double.isNaN(gpu) ? "Indisponível" : percent(gpu/100)); gpuBar.setProgress(Double.isNaN(gpu) ? 0 : gpu/100);
                    cpuTemperature.setText(temperature(result.get("cpuTemp"))); gpuTemperature.setText(temperature(result.get("gpuTemp")));
                });
            } catch (IOException ignored) {
                Platform.runLater(() -> { gpuUsage.setText("Indisponível"); gpuBar.setProgress(0); cpuTemperature.setText("Indisponível"); gpuTemperature.setText("Indisponível"); });
            }
        }, 1, 12, TimeUnit.SECONDS);
        log("MONITORAMENTO: iniciadas leituras locais de CPU, RAM, GPU, sensores disponíveis e armazenamento.");
    }

    private static double number(String text) { try { return Double.parseDouble(text); } catch(NumberFormatException e) { return Double.NaN; } }
    private static String temperature(String text) { double n=number(text); return Double.isNaN(n) ? "Indisponível" : String.format(java.util.Locale.forLanguageTag("pt-BR"), "%.0f °C", n); }
    private static String percent(double value) { return String.format(java.util.Locale.forLanguageTag("pt-BR"), "%.0f%%", Math.max(0, Math.min(1, value))*100); }
    private static String gib(long value) { return String.format(java.util.Locale.forLanguageTag("pt-BR"), "%.1f GiB", value/1073741824.0); }

    private boolean readTheme() {
        java.util.Properties settings = new java.util.Properties();
        try (var in = Files.newInputStream(preferencesFile)) {
            settings.load(in); return "dark".equals(settings.getProperty("theme"));
        } catch (IOException ignored) { return false; }
    }

    private void applyTheme(boolean dark, boolean persist) {
        darkMode = dark;
        root.getStyleClass().removeAll("theme-dark", "theme-light");
        root.getStyleClass().add(dark ? "theme-dark" : "theme-light");
        if (brandLogo != null) {
            ColorAdjust white = new ColorAdjust(); white.setBrightness(1);
            brandLogo.setEffect(dark ? white : null);
        }
        if (persist) {
            java.util.Properties settings = new java.util.Properties();
            settings.setProperty("theme", dark ? "dark" : "light");
            try {
                Files.createDirectories(preferencesFile.getParent());
                try (var out = Files.newOutputStream(preferencesFile)) { settings.store(out, "InfinityDesk appearance"); }
                log("PREFERÊNCIA: aplicado e salvo o modo " + (dark ? "escuro." : "claro."));
            } catch (IOException error) { notifyUser("O tema foi aplicado, mas não foi possível salvar a preferência nesta pasta."); }
        }
    }

    private VBox stat(String title, Label value, String hint, String tone) {
        value.getStyleClass().setAll("stat-value", tone);
        VBox box = card(label(title, "eyebrow"), value, wrap(hint, "muted"));
        box.setMaxWidth(Double.MAX_VALUE); box.setMinWidth(0); return box;
    }

    private void scan() {
        if(busy || nativeBusy) { notifyUser("Aguarde a operação atual terminar."); return; }
        int epoch=++scanEpoch;
        busy=true; nativeState(true,"Consultando os dispositivos e o Windows Update…"); refreshBusy(); scan.setText("Analisando…");
        cancelScan.setVisible(true); cancelScan.setManaged(true);
        scanStatus.setText("Consultando os dispositivos e o Windows Update. A busca online pode levar alguns minutos.");
        log("ANÁLISE: iniciada consulta real ao inventário e Windows Update.");
        scanTask=operations.submit(() -> {
            try {
                var result=WindowsService.run("scan",Map.of(),false);
                var found=new ArrayList<Driver>();
                for(int i=0;i<result.count();i++) found.add(new Driver(result,i));
                Platform.runLater(() -> {
                    if(epoch!=scanEpoch) return;
                    drivers.setAll(found); analyzed=true;
                    for(Driver d:drivers) d.selected.addListener((o,a,b) -> {
                        if(b && !syncing) drivers.stream().filter(other -> other!=d && other.target.equals(d.target)).forEach(other -> other.selected.set(false));
                        updateSelection();
                    });
                    total.setText(result.get("inventoryCount")); missing.setText(result.get("missingCount"));
                    updates.setText(result.get("wuState").equals("ok")?result.get("updateCount"):result.get("updateCount").equals("0")?"—":result.get("updateCount")+"+");
                    scanStatus.setText(result.get("message"));
                    finishAnalysis(); applyFilter();
                    log("ANÁLISE: " + result.get("inventoryCount") + " dispositivos; " + result.get("missingCount") + " sem driver; " + result.get("updateCount") + " oferta(s) de driver. " + result.get("message"));
                    notifyUser(result.get("message"));
                });
            } catch(Exception error) {
                Platform.runLater(() -> { if(epoch==scanEpoch) { finishAnalysis(); scanStatus.setText("Análise não concluída: " + error.getMessage()); reportError("Analisar computador",error); } });
            }
        });
    }

    private void finishAnalysis() { busy=false; nativeState(false,"Análise encerrada."); cancelScan.setVisible(false); cancelScan.setManaged(false); scan.setText("Analisar novamente"); refreshBusy(); }
    private void cancelAnalysis() { ++scanEpoch; if(scanTask!=null) scanTask.cancel(true); finishAnalysis(); scanStatus.setText("Análise cancelada. Os resultados anteriores não foram atualizados."); log("CANCELADO: consulta ao Windows Update; nenhuma instalação iniciada."); }

    private void applyFilter() {
        String query = search.getText() == null ? "" : search.getText().strip().toLowerCase(java.util.Locale.ROOT);
        String kind = filter.getValue();
        filtered.setPredicate(d -> (d.name + " " + d.hardware + " " + d.category.name() + " " + d.category.title()).toLowerCase(java.util.Locale.ROOT).contains(query)
                && (!"Ausentes".equals(kind) || d.missing) && (!"Atualizações".equals(kind) || d.offered()));
        for(int i=0;i<statCards.size();i++) {var c=statCards.get(i);c.getStyleClass().remove("stat-filter-active");if(i==filter.getSelectionModel().getSelectedIndex()) c.getStyleClass().add("stat-filter-active");}
        renderRows(); updateSelection();
    }
    private void chooseFilter(int index) {search.clear();filter.getSelectionModel().select(index);applyFilter();}

    private void renderRows() {
        rows.getChildren().clear();
        if (filtered.isEmpty()) {
            VBox empty = new VBox(12, label("◈", "empty-icon"), label(!analyzed ? "Vamos conhecer seu computador?" : "Nenhum item neste filtro", "card-title"),
                    wrap(!analyzed ? "Clique em Analisar computador para consultar os dispositivos e o Windows Update." : "Confira o resultado da análise acima ou altere os filtros.", "muted"));
            empty.setAlignment(Pos.CENTER); empty.getStyleClass().add("empty-state"); rows.getChildren().add(empty); return;
        }
        driverList.setPrefHeight(Math.min(530,Math.max(230,filtered.size()*235)));rows.getChildren().add(driverList);driverList.refresh();
    }
    private HBox driverRow(Driver d) {
        CheckBox check=new CheckBox();check.setSelected(d.selected.get());check.setDisable(busy||nativeBusy||!d.installable());
        check.setOnAction(e -> {d.selected.set(check.isSelected());updateSelection();});
        String status=d.missing?"Driver ausente":d.problem.equals("22")?"Desativado":d.installable()?"Atualização disponível":d.offered()?"Requer verificação":d.problem.equals("0")?"Dispositivo reconhecido":"Verificar dispositivo";
        Label badge=label(status,d.missing?"status missing-status":"status update-status");
        VBox details=new VBox(8,wrap(d.category.title(),"driver-title"),new HBox(10,label(d.category.name(),"source"),badge),wrap(d.category.purpose(),"muted"));
        details.setMinWidth(0);HBox.setHgrow(details,Priority.ALWAYS);
        details.getChildren().add(wrap("Versão instalada: "+d.current+(d.offered()?"  •  Oferecida: "+d.available:""),"version"));
        if(d.problem.equals("22")) details.getChildren().add(wrap("Este dispositivo está desativado no Windows. Instalar outro driver não o habilita.","muted"));
        else if(!d.problem.isBlank() && !d.problem.equals("0") && !d.missing) details.getChildren().add(wrap(d.problem.equals("43")?"O Windows interrompeu este dispositivo porque ele relatou um problema. O app pode verificar o driver, mas a falha também pode estar no hardware.":"O Windows relatou um problema neste dispositivo. Verifique o driver e, se a falha continuar, o próprio equipamento.","muted"));
        if(!d.reason.isBlank() && !d.problem.equals("22")) details.getChildren().add(wrap(d.reason,"muted"));
        TitledPane technical=new TitledPane("Detalhes técnicos",new VBox(6,wrap(d.name,"muted"),wrap("Identificador: "+d.hardware,"muted"),wrap("Código do Windows: "+d.problem,"muted")));
        technical.setExpanded(false);details.getChildren().add(technical);
        VBox actions=new VBox(8);actions.setAlignment(Pos.CENTER_RIGHT);actions.setMinWidth(165);
        if(d.installable()) {
            Button one=button("Instalar", "primary");one.setDisable(busy||nativeBusy);one.setOnAction(e -> installWindowsUpdates(List.of(d)));
            actions.getChildren().addAll(label("Windows Update","source"),one);
        } else if(!d.problem.equals("22")) {
            Button find=button("Verificar driver", "secondary");find.setDisable(busy||nativeBusy);find.setOnAction(e -> searchCatalog(d));
            actions.getChildren().add(find);
        }
        HBox row=new HBox(14,check,details,actions);row.setAlignment(Pos.CENTER_LEFT);row.getStyleClass().add("driver-row");return row;
    }

    private void updateSelection() {
        long count = drivers.stream().filter(d -> d.selected.get()).count();
        selection.setText(count == 0 ? "Nenhum driver selecionado" : count + (count == 1 ? " driver selecionado" : " drivers selecionados"));
        selection.getStyleClass().setAll("label", "card-title");
        install.setText(count == 0 ? "Instalar selecionados" : "Instalar selecionados (" + count + ")");
        install.setDisable(count == 0 || busy || nativeBusy);
        syncing = true;
        long visibleSelected = filtered.stream().filter(d -> d.selected.get()).count();
        long available=filtered.stream().filter(Driver::installable).count();
        selectAll.setSelected(available>0 && visibleSelected == available);
        selectAll.setIndeterminate(visibleSelected > 0 && visibleSelected < available);
        selectAll.setDisable(busy || nativeBusy || available==0); syncing = false;
    }

    private void refreshBusy() {
        scan.setDisable(busy || nativeBusy); progress.setVisible(busy); progress.setManaged(busy);
        search.setDisable(busy); filter.setDisable(busy); renderRows(); updateSelection();
    }

    private void installWindowsUpdates() {
        installWindowsUpdates(drivers.stream().filter(d -> d.selected.get() && d.installable()).toList());
    }
    private void installWindowsUpdates(List<Driver> chosen) {
        if (chosen.isEmpty() || busy || nativeBusy) return;
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION);
        alert.initOwner(stage); alert.setTitle("Instalar drivers pelo Windows Update"); styleDialog(alert.getDialogPane());
        alert.setHeaderText("Instalar " + chosen.size() + " driver(s) selecionado(s)?");
        VBox body=new VBox(14,wrap(chosen.stream().map(d -> d.name+" • "+d.available).collect(java.util.stream.Collectors.joining("\n")),"card-title"),
                wrap("O app fará um backup e exigirá um novo ponto de restauração antes de baixar e instalar. Se a proteção falhar, nada será instalado. O Windows pode solicitar reinicialização ao final.","muted"));
        var licenses=chosen.stream().filter(d -> !d.license.isBlank()).toList();
        CheckBox accept=new CheckBox("Li e aceito os termos de licença dos pacotes selecionados."); accept.setWrapText(true);
        if(!licenses.isEmpty()) { TextArea text=new TextArea(licenses.stream().map(d -> d.name+"\n"+d.license).collect(java.util.stream.Collectors.joining("\n\n"))); text.setEditable(false); text.setWrapText(true); text.setPrefRowCount(7); body.getChildren().addAll(text,accept); }
        alert.getDialogPane().setContent(body); alert.getDialogPane().setPrefWidth(700);
        ButtonType proceed=new ButtonType("Baixar e instalar",ButtonBar.ButtonData.OK_DONE); alert.getButtonTypes().setAll(proceed,ButtonType.CANCEL);
        if(!licenses.isEmpty()) alert.getDialogPane().lookupButton(proceed).disableProperty().bind(accept.selectedProperty().not());
        if(alert.showAndWait().orElse(ButtonType.CANCEL)!=proceed) { log("CANCELADO: instalação de atualizações de drivers antes de iniciar."); return; }
        String keys=chosen.stream().map(d -> d.key+"|"+d.licenseHash).collect(java.util.stream.Collectors.joining("\n"));
        runOperation("Baixar e instalar drivers do Windows Update", () -> WindowsService.run("updateDrivers",Map.of("updates",keys,"acceptLicenses",Boolean.toString(accept.isSelected()),"safetyRoot",AppPaths.data("safety-backups").toString()),true), result -> {
            for(int i=0;i<result.count();i++) log("WINDOWS UPDATE: "+result.get("installed."+i+".name")+" • "+result.get("installed."+i+".message"));
            drivers.forEach(d -> d.selected.set(false));
            notifyUser(result.get("message") + " Backup: " + result.get("safety"));
            scanStatus.setText(result.get("message")+" Faça uma nova análise após concluir/reiniciar o Windows.");
            pointsLoaded=false;
        });
    }

    private void searchCatalog(Driver device) {
        if(device.problem.equals("22")) {notifyUser("O dispositivo está desativado no Windows. Nenhuma instalação foi iniciada.");return;}
        runOperation("Identificar driver para "+device.category.title(),
            () -> CatalogRecommendation.find(catalog,device.hardware,device.instance,AppPaths.data("downloads"),message -> Platform.runLater(() -> notifyUser(message))),
            result -> {
                if(result.match()==null) {notifyUser(result.message());log("VERIFICAÇÃO: "+device.name+"; "+result.message());return;}
                var match=result.match();
                Alert dialog=new Alert(Alert.AlertType.CONFIRMATION);dialog.initOwner(stage);styleDialog(dialog.getDialogPane());dialog.setTitle("Driver compatível identificado");
                dialog.setHeaderText((match.value("action").equals("reinstall")?"Reinstalação: ":"Driver verificado: ")+device.category.title());
                dialog.getDialogPane().setContent(new VBox(14,wrap(device.category.name()+" • "+device.category.purpose(),"card-title"),
                    wrap("Versão instalada: "+match.value("currentVersion")+"\nVersão verificada: "+match.value("offeredVersion")+"\nData do driver: "+match.value("driverDate"),"muted"),
                    wrap((match.value("action").equals("reinstall")?"Esta é a mesma versão instalada. A reinstalação pode ajudar no problema relatado pelo Windows, mas não corrige defeitos físicos. ":"")+result.message()+" O Windows fará a validação final. Antes de instalar, o app exige backup e um novo ponto de restauração.","muted")));
                dialog.getDialogPane().setPrefWidth(650);
                ButtonType proceed=new ButtonType(match.value("action").equals("reinstall")?"Reinstalar driver":"Instalar driver",ButtonBar.ButtonData.OK_DONE);dialog.getButtonTypes().setAll(proceed,ButtonType.CANCEL);
                if(dialog.showAndWait().orElse(ButtonType.CANCEL)!=proceed) {log("CANCELADO: instalação de driver verificado para "+device.name);return;}
                runOperation("Instalar driver verificado",()->WindowsService.run("installCatalog",Map.of("folder",match.inspection().get("folder"),"indices",Integer.toString(match.index()),"safetyRoot",AppPaths.data("safety-backups").toString()),true),installed->{
                    notifyUser(installed.get("message"));scanStatus.setText(installed.get("message")+" Faça uma nova análise para atualizar a lista.");pointsLoaded=false;
                });
            });
    }

    private void backupPage() {
        backupControls.clear();
        content.getChildren().addAll(label("Backup e Restauração", "page-title"),
                wrap("Guarde os drivers antes de formatar e recupere-os quando precisar.", "subtitle"));
        Button export = nativeButton("Exportar backup .pkgid", "primary"); export.setOnAction(e -> exportBackup());
        Button restore = nativeButton("Selecionar arquivo .pkgid", "secondary"); restore.setOnAction(e -> importBackup());
        Button create = nativeButton("Criar ponto de restauração", "primary");
        create.setOnAction(e -> runOperation("Criar ponto de restauração", () -> WindowsService.run("createPoint", Map.of(), true), result -> {
            renderRestorePoints(result); notifyUser("Ponto de restauração criado e confirmado no Windows.");
        }));
        Button refresh = nativeButton("Atualizar lista", "secondary"); refresh.setOnAction(e -> refreshRestorePoints(true));
        HBox pointHeading = new HBox(12, label("Ponto de restauração disponível", "section-title"));
        Region spacer = new Region(); HBox.setHgrow(spacer, Priority.ALWAYS); pointHeading.getChildren().addAll(spacer, refresh);
        content.getChildren().addAll(card(label("Exportar drivers", "section-title"), wrap("Exportar pacotes de driver para uma pasta, pendrive ou HD externo. O backup será realizado dos drivers instalados no momento.", "muted"),
                    wrap("Arquivo InfinityDesk .pkgid • Inclui os pacotes de terceiros exportáveis pelo Windows; aplicativos auxiliares dos fabricantes não fazem parte do backup.", "footnote"), export),
                card(label("Importar Backup de Drivers", "section-title"), wrap("Ao importar conferir os pacotes compatíveis e permitir selecionar quais reinstalar.", "muted"), restore),
                card(pointHeading, pointStatus, restoreRows, create,
                    wrap("Restaurar um ponto desfaz alterações do sistema e pode reiniciar o computador. Para formatar, mantenha o arquivo .pkgid fora da unidade que será apagada.", "footnote")), nativeStatus);
        if (!pointsLoaded && !nativeBusy) refreshRestorePoints(false);
    }

    private void historyPage() {
        reloadHistory();
        history.setPlaceholder(label("As ações realizadas pelo InfinityDesk aparecerão aqui.", "muted"));
        history.setPrefHeight(470);
        history.setCellFactory(list -> new ListCell<>() {
            private final Label text = wrap("", "history-entry");
            { text.maxWidthProperty().bind(list.widthProperty().subtract(60)); }
            @Override protected void updateItem(String item, boolean empty) { super.updateItem(item, empty); setText(null); text.setText(empty ? "" : item); setGraphic(empty ? null : text); }
        });
        Button save = button("Exportar histórico", "secondary"); save.setOnAction(e -> {
            FileChooser chooser = new FileChooser(); chooser.setTitle("Exportar histórico"); chooser.setInitialFileName("infinitydesk-historico.txt");
            File destination = chooser.showSaveDialog(stage); if (destination == null) return;
            try { Files.write(destination.toPath(), history.getItems(), java.nio.charset.StandardCharsets.UTF_8); log("EXPORTAÇÃO: histórico salvo em " + destination); notifyUser("Histórico exportado."); }
            catch(IOException error) { notifyUser("Não foi possível exportar o histórico: " + error.getMessage()); }
        });
        content.getChildren().addAll(label("Histórico de atividades", "page-title"), wrap("Ações realizadas pelo InfinityDesk neste computador, com data, horário e resultado. Os registros ficam salvos entre sessões.", "subtitle"), save, card(history));
    }

    private void preferencesPage() {
        ToggleGroup themes = new ToggleGroup();
        RadioButton light = new RadioButton("Modo claro"); light.setToggleGroup(themes); light.getStyleClass().add("theme-choice");
        RadioButton dark = new RadioButton("Modo escuro"); dark.setToggleGroup(themes); dark.getStyleClass().add("theme-choice");
        themes.selectToggle(darkMode ? dark : light);
        themes.selectedToggleProperty().addListener((o, before, after) -> { if (after != null) applyTheme(after == dark, true); });
        VBox appearance = card(label("Aparência", "section-title"), wrap("Escolha como o InfinityDesk aparece para você. Sua preferência fica salva neste computador.", "muted"), new HBox(18, light, dark));
        CheckBox windows = new CheckBox("Priorizar o Windows Update"); windows.setSelected(true); windows.setDisable(true);
        CheckBox official = new CheckBox("Buscar pacotes no catálogo oficial quando necessário"); official.setSelected(true); official.setDisable(true);
        CheckBox backup = new CheckBox("Fazer backup antes de instalar"); backup.setSelected(true); backup.setDisable(true);
        CheckBox checkpoint = new CheckBox("Exigir ponto de restauração antes de instalar"); checkpoint.setSelected(true); checkpoint.setDisable(true);
        content.getChildren().addAll(label("Do seu jeito. Com proteção.", "page-title"), wrap("Fontes e proteções usadas nas operações reais do Windows.", "subtitle"),
                appearance,
                card(label("Fontes de drivers", "section-title"), windows, official, wrap("Instale ofertas do Windows Update dentro do app. A busca alternativa consulta pacotes de fabricantes publicados no Catálogo Microsoft e baixa os arquivos sem abrir o navegador.", "muted")),
                card(label("Antes de qualquer mudança", "section-title"), backup, checkpoint, wrap("Se a proteção não puder ser preparada, a instalação será bloqueada com uma explicação. Nada será instalado sem a sua seleção.", "muted")),
                wrap("Os downloads do catálogo têm hash conferido; arquitetura, IDs e assinatura são analisados antes de permitir a instalação. Nenhum driver é instalado automaticamente ao analisar o computador.", "footnote"));
    }

    private Button nativeButton(String text, String style) { Button button = button(text, style); button.getStyleClass().add("native-action"); button.setDisable(nativeBusy); backupControls.add(button); return button; }
    private void nativeState(boolean value, String message) { nativeBusy=value; backupControls.forEach(b -> b.setDisable(value)); root.lookupAll(".native-action").forEach(n -> n.setDisable(value)); nativeStatus.setText(message); scan.setDisable(value || busy); renderRows(); updateSelection(); }
    @FunctionalInterface private interface Work<T> { T execute() throws Exception; }
    private <T> void runOperation(String title, Work<T> work, Consumer<T> done) {
        if (nativeBusy) { notifyUser("Aguarde a operação atual terminar."); return; }
        nativeState(true, title + "… Aguarde o Windows; se solicitado, autorize a operação como administrador.");
        notifyUser(title + " em andamento…"); log("INÍCIO: " + title);
        operations.submit(() -> {
            try {
                T result = work.execute();
                Platform.runLater(() -> {
                    nativeState(false, "Operação concluída. As alterações e resultados ficam no histórico."); reloadHistory(); log("CONCLUÍDO: " + title);
                    try { done.accept(result); } catch(RuntimeException error) { reportError(title, error); }
                });
            } catch(Exception error) {
                Platform.runLater(() -> { nativeState(false, "A operação não foi concluída. Consulte o histórico."); reloadHistory(); reportError(title, error); });
            }
        });
    }
    private void reportError(String title, Exception error) {
        String message = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
        log("ERRO: " + title + ": " + message); notifyUser(message);
        Alert dialog = new Alert(Alert.AlertType.ERROR); styleDialog(dialog.getDialogPane()); dialog.initOwner(stage); dialog.setTitle(title); dialog.setHeaderText("Não foi possível concluir"); dialog.setContentText(message); dialog.showAndWait();
    }
    private void styleDialog(DialogPane pane) { pane.getStylesheets().add(getClass().getResource("/styles.css").toExternalForm()); pane.getStyleClass().add(darkMode ? "theme-dark" : "theme-light"); }

    private void exportBackup() {
        FileChooser chooser = new FileChooser(); chooser.setTitle("Salvar backup InfinityDesk");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Backup InfinityDesk (*.pkgid)", "*.pkgid"));
        chooser.setInitialFileName("InfinityDesk-" + java.time.LocalDate.now() + ".pkgid");
        File file = chooser.showSaveDialog(stage); if (file == null) return;
        Path destination = file.toPath().toAbsolutePath();
        if (!destination.toString().toLowerCase(java.util.Locale.ROOT).endsWith(".pkgid")) destination=Path.of(destination+".pkgid");
        Path target = destination;
        if (Files.exists(target)) { notifyUser("Esse arquivo já existe. Escolha outro nome para preservar o backup anterior."); return; }
        runOperation("Exportar backup de drivers", () -> WindowsService.run("export", Map.of("destination", target.toString()), true), result -> notifyUser(result.count() + " pacotes exportados para " + result.get("path")));
    }

    private record ImportPreview(BackupArchive.Validated backup, WindowsService.Result result) { }
    private void importBackup() {
        FileChooser chooser = new FileChooser(); chooser.setTitle("Importar Backup de Drivers");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Backup InfinityDesk (*.pkgid)", "*.pkgid"));
        File source = chooser.showOpenDialog(stage); if (source == null) return;
        runOperation("Verificar backup " + source.getName(), () -> {
            var backup = BackupArchive.open(source.toPath(), AppPaths.data("imports"));
            var result = WindowsService.run("inspect", Map.of("folder", backup.folder().toString()), false);
            return new ImportPreview(backup, result);
        }, this::chooseImportPackages);
    }

    private void chooseImportPackages(ImportPreview preview) {
        Dialog<ButtonType> dialog = new Dialog<>(); dialog.initOwner(stage); dialog.setTitle("Selecionar drivers do backup");
        styleDialog(dialog.getDialogPane()); dialog.setHeaderText("Escolha quais pacotes deseja reinstalar");
        VBox packages = new VBox(12); var choices = new java.util.LinkedHashMap<String,CheckBox>();
        for (int i=0; i<preview.result().count(); i++) {
            String prefix="package."+i+".";
            boolean compatible=Boolean.parseBoolean(preview.result().get(prefix+"compatible"));
            CheckBox check = new CheckBox(preview.result().get(prefix+"name")); check.setWrapText(true); check.setDisable(!compatible);
            choices.put(preview.result().get(prefix+"id"), check);
            packages.getChildren().add(card(check, wrap(preview.result().get(prefix+"provider") + " • " + preview.result().get(prefix+"driverVersion"), "muted"),
                    wrap(compatible ? "Compatibilidade preliminar por hardware e arquitetura. Validação final pelo Windows." : "Nenhuma correspondência de hardware e arquitetura nesta máquina.", "footnote")));
        }
        if (choices.isEmpty()) packages.getChildren().add(wrap("Este backup contém um inventário sem pacotes de terceiros. Não há drivers para reinstalar.", "muted"));
        ScrollPane scroll = new ScrollPane(packages); scroll.setFitToWidth(true); scroll.setPrefViewportHeight(310); scroll.getStyleClass().add("main-scroll");
        dialog.getDialogPane().setContent(new VBox(14, scroll, wrap("Antes de instalar: backup automático dos drivers atuais e novo ponto de restauração. Se a proteção falhar, nada será instalado. O Windows verifica os pacotes e pode manter um driver de melhor classificação.", "muted")));
        dialog.getDialogPane().setPrefWidth(720);
        ButtonType installSelected = new ButtonType("Reinstalar selecionados", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(installSelected, ButtonType.CANCEL);
        Node installButton = dialog.getDialogPane().lookupButton(installSelected); installButton.setDisable(true);
        choices.values().forEach(c -> c.selectedProperty().addListener((o,a,b) -> installButton.setDisable(choices.values().stream().noneMatch(CheckBox::isSelected))));
        if (dialog.showAndWait().orElse(ButtonType.CANCEL) != installSelected) { log("CANCELADO: importação do backup antes da instalação."); return; }
        String ids = choices.entrySet().stream().filter(e -> e.getValue().isSelected()).map(Map.Entry::getKey).collect(java.util.stream.Collectors.joining("\n"));
        runOperation("Importar drivers selecionados", () -> WindowsService.run("install", Map.of("folder", preview.backup().folder().toString(), "ids", ids,
                "safetyRoot", AppPaths.data("safety-backups").toString()), true), result -> {
            long failures=0;
            for(int i=0;i<result.count();i++) if (!List.of("0","3010").contains(result.get("installed."+i+".code"))) failures++;
            notifyUser("Importação processada pelo Windows. " + failures + " pacote(s) com erro." + (Boolean.parseBoolean(result.get("reboot")) ? " Reinicialização necessária; reinicie quando estiver pronto." : " Consulte o histórico para os resultados.") + " Backup de segurança: " + result.get("safety"));
            pointsLoaded=false;
        });
    }

    private void refreshRestorePoints(boolean admin) {
        if (nativeBusy) return;
        nativeState(true, "Consultando pontos de restauração no Windows…"); pointStatus.setText("Consultando pontos de restauração…");
        operations.submit(() -> {
            try {
                var result=WindowsService.run("points", Map.of(), admin);
                Platform.runLater(() -> { nativeState(false, "Lista de pontos atualizada."); renderRestorePoints(result); log("CONSULTA: " + result.count() + " ponto(s) de restauração encontrado(s)."); });
            } catch(IOException error) {
                Platform.runLater(() -> { nativeState(false, "Não foi possível consultar os pontos."); pointStatus.setText("Não foi possível consultar: " + error.getMessage() + " Clique em Atualizar lista para consultar como administrador."); log("ERRO DE CONSULTA: pontos de restauração: " + error.getMessage()); });
            }
        });
    }
    private void renderRestorePoints(WindowsService.Result result) {
        pointsLoaded=true; restoreRows.getChildren().clear();
        pointStatus.setText(result.count() == 0 ? "Nenhum ponto de restauração disponível no Windows." : result.count()+" ponto(s) disponível(is). Data e horário locais do Windows.");
        for (int i=0; i<result.count(); i++) {
            String prefix="point."+i+".", id=result.get(prefix+"id"), date=result.get(prefix+"date"), name=result.get(prefix+"name");
            VBox text=new VBox(6, wrap(name, "card-title"), label(date + "  •  ID " + id, "muted")); text.setMinWidth(0); HBox.setHgrow(text, Priority.ALWAYS);
            Button restore=nativeButton("Restaurar", "secondary"); restore.setOnAction(e -> restorePoint(id,name,date));
            HBox row=new HBox(16,text,restore); row.setAlignment(Pos.CENTER_LEFT); row.getStyleClass().add("restore-row"); restoreRows.getChildren().add(row);
        }
    }
    private void restorePoint(String id, String name, String date) {
        Alert dialog=new Alert(Alert.AlertType.WARNING); dialog.initOwner(stage); styleDialog(dialog.getDialogPane()); dialog.setTitle("Restaurar o Windows"); dialog.setHeaderText("Restaurar o sistema para " + date + "?");
        CheckBox acknowledge=new CheckBox("Salvei meu trabalho e entendo que o computador pode reiniciar."); acknowledge.setWrapText(true);
        dialog.getDialogPane().setContent(new VBox(16, wrap(name + " (ID " + id + ")\n\nAplicativos, drivers e configurações posteriores ao ponto podem ser desfeitos. A restauração será iniciada pelo Windows e pode reiniciar esta máquina. Não interrompa o processo.","muted"), acknowledge));
        dialog.getDialogPane().setPrefWidth(590);
        ButtonType restore=new ButtonType("Restaurar o Windows",ButtonBar.ButtonData.OK_DONE); dialog.getButtonTypes().setAll(ButtonType.CANCEL,restore);
        Node action=dialog.getDialogPane().lookupButton(restore); action.disableProperty().bind(acknowledge.selectedProperty().not());
        if(dialog.showAndWait().orElse(ButtonType.CANCEL) != restore) { log("CANCELADO: restauração do ponto ID " + id + "."); return; }
        runOperation("Solicitar restauração do Windows para " + date, () -> WindowsService.run("restorePoint",Map.of("id",id),true), result -> notifyUser(result.get("message")));
    }

    private void reloadHistory() {
        try { history.getItems().setAll(ActivityLog.read()); }
        catch(IOException error) { notifyUser("Não foi possível ler o histórico salvo: " + error.getMessage()); }
    }
    private void log(String message) {
        try { history.getItems().add(0, ActivityLog.append(message)); }
        catch(IOException error) { history.getItems().add(0, ActivityLog.format(OffsetDateTime.now(), message)); notifyUser("O histórico não pôde ser salvo nesta pasta: " + error.getMessage()); }
    }
    @Override public void stop() { monitoring.shutdownNow(); operations.shutdown(); try { ActivityLog.append("SESSÃO: InfinityDesk encerrado."); } catch(IOException ignored) { } }
    private void notifyUser(String message) { toast.setText(message); toast.setVisible(true); toast.setManaged(true); }
    private static Label label(String text, String style) { Label l = new Label(text); l.getStyleClass().addAll(style.split(" ")); return l; }
    private static Label wrap(String text, String style) { Label l = label(text, style); l.setWrapText(true); l.setMaxWidth(Double.MAX_VALUE); return l; }
    private static Button button(String text, String style) { Button b = new Button(text); b.getStyleClass().add(style); b.setMinHeight(42); return b; }
    private static VBox card(Node... children) { VBox v = new VBox(16, children); v.getStyleClass().add("card"); return v; }
    private static final class Driver {
        final String name, hardware, current, available, source, key, target, license, licenseHash, problem, reason, instance, status; final DriverCategory category; final boolean missing;
        final BooleanProperty selected = new SimpleBooleanProperty(false);
        Driver(WindowsService.Result result,int index) {
            String p="driver."+index+".";
            name=result.get(p+"name"); hardware=result.get(p+"hardware"); current=result.get(p+"current"); available=result.get(p+"available"); source=result.get(p+"source");
            missing=Boolean.parseBoolean(result.get(p+"missing")); key=result.get(p+"key"); target=result.get(p+"target"); license=result.get(p+"license"); licenseHash=result.get(p+"licenseHash");
            problem=result.get(p+"problem"); reason=result.get(p+"reason");instance=result.get(p+"instance");status=result.get(p+"status");
            category=DriverCategory.identify(result.get(p+"deviceClass"),name,hardware);
        }
        boolean installable() { return !key.isBlank() && !problem.equals("22"); }
        boolean offered() {return status.equals("offered") && !problem.equals("22");}
    }
    public static void main(String[] args) { launch(args); }
}
