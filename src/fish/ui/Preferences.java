package fish.ui;

import java.awt.Font;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import javafx.animation.KeyFrame;
import javafx.animation.PauseTransition;
import javafx.animation.Timeline;
import javafx.collections.FXCollections;
import javafx.css.PseudoClass;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.*;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.util.Duration;
import fish.install.UserInstaller;
import fish.model.*;
import fish.security.KioskMode;

/** One indexed settings surface, with shared profile and keyboard editors and current-user portable install. */
public final class Preferences {
    public static final List<String> CATEGORIES=List.of("Appearance","Profiles","Shortcuts","Keyboard Shortcuts","General","Updates");
    public static final String CUSTOM_COLOR="Custom color";
    private final Workspace workspace;
    private final ListView<String> navigation=new ListView<>(FXCollections.observableArrayList(CATEGORIES));
    private final StackPane pages=new StackPane();
    private final Map<String,Node> pageMap=new LinkedHashMap<>();
    private final Map<String,TopicPage> topicPages=new HashMap<>();
    private final ComboBox<UpdateSettings.Channel> updateChannel=new ComboBox<>(
            FXCollections.observableArrayList(UpdateSettings.Channel.values()));
    private final CheckBox startup,skipQueueNotice,autoResetTypingErrors,clickableFunctionKeys,acsStylePaste,window,pane,tint,reducedMotion,checkUpdates,startupPatches;
    private final CheckBox keyboardBuffering=new CheckBox("Keyboard buffering"),doubleClickEnter=new CheckBox("Double-click to send Enter");
    private final List<CheckBox> info=new ArrayList<>();
    private final ComboBox<Object> theme=new ComboBox<>();
    private final CheckBox gradients=new CheckBox("Use gradient backgrounds");
    private final Set<AppTheme> flatThemes=EnumSet.noneOf(AppTheme.class);
    private final CheckBox faintCursor=new CheckBox("Keep a faint cursor while it blinks");
    private final ComboBox<String> palette=new ComboBox<>();
    private final PrimaryColorBar primaryColor=new PrimaryColorBar(this::primaryChanged);
    private final ToggleButton showPrimaryColor=new ToggleButton("Edit color");
    private final HBox palettePreviewStrip=new HBox(10);
    private final Label[] palettePreviewSamples={
            new Label("Primary"),new Label("Header"),new Label("Accent"),new Label("Warning"),new Label("Error")
    };
    private final ComboBox<Appearance.CursorStyle> cursorStyle=new ComboBox<>(FXCollections.observableArrayList(Appearance.CursorStyle.values()));
    private final ComboBox<String> family=new ComboBox<>();
    private final ComboBox<StartupChoice> startupChoice=new ComboBox<>();
    private final TextField fontPath=new TextField();
    private final Map<String,Node> targets=new HashMap<>();
    private String defaultCustomColor;
    private boolean loading,saving,ended,syncing,applying,unsaved,closeRequested,conflict,editPending;
    private final Timeline edits=new Timeline(new KeyFrame(Duration.millis(300),e -> apply()));
    private final Timeline writes=new Timeline(new KeyFrame(Duration.millis(200),e -> persist()));
    private long generation;
    private String validation="",saveFailure="";
    public final KeyboardEditor keyboard;
    public final ProfilesEditor profiles;
    private final DesktopShortcutForm shortcuts;
    private final Label error=new Label(" ");
    private final Label fontStatus=note(""),paletteStatus=note("");
    private final Button retryButton,reloadButton;
    private final Stage dialog;
    private Draft saved;
    private Shared baseline;

    private record StartupChoice(UUID id,String label) {
        @Override public String toString() { return label; }
    }
    private record Shared(Appearance appearance,AppTheme theme,boolean tint,boolean startup,UUID startupLayout,boolean skipQueueNotice,boolean autoResetTypingErrors,boolean clickableFunctionKeys,boolean acsStylePaste,boolean keyboardBuffering,boolean doubleClickEnter,UpdateSettings updates,Map<String,String> keys) {}
    private Shared currentShared() {
        return new Shared(workspace.appearanceSettings(),Ui.selectedTheme(),workspace.highlightActive(),workspace.connectOnStartup(),
                workspace.startupLayout(),workspace.skipQueueNotice(),workspace.autoResetTypingErrors(),workspace.clickableFunctionKeys(),workspace.acsStylePaste(),workspace.keyboardBuffering(),workspace.doubleClickEnter(),workspace.updateSettings(),workspace.shortcutOverrides());
    }
    private record Draft(boolean startup,UUID startupLayout,boolean skipQueueNotice,boolean autoResetTypingErrors,boolean clickableFunctionKeys,boolean acsStylePaste,boolean keyboardBuffering,boolean doubleClickEnter,Object theme,Appearance.FontChoice font,boolean window,boolean pane,boolean tint,boolean reducedMotion,Set<AppTheme> flatThemes,
                         Appearance.PaneInfo info,Appearance.CursorStyle cursorStyle,String terminalPalette,boolean faintCursor,UpdateSettings updates,Map<String,String> keys) {}

    public Preferences(Workspace workspace,String category) {
        this.workspace=workspace;
        this.dialog=Ui.dialogStage(workspace.stage(),"Settings",false);
        Appearance a=workspace.appearanceSettings();
        cursorStyle.setValue(a.cursorStyle());
        faintCursor.setSelected(a.faintCursor());
        startup=new CheckBox("Reconnect restored panes when Fish opens"); startup.setSelected(workspace.connectOnStartup());
        loadStartupChoices(workspace.startupLayout());
        startupChoice.setOnAction(e -> { if (!loading && startupChoice.getValue()!=null) edited(false); });
        skipQueueNotice=new CheckBox("Skip the message queue in-use notice");
        skipQueueNotice.setId("prefs-skip-queue-notice");
        skipQueueNotice.setSelected(workspace.skipQueueNotice());
        skipQueueNotice.setTooltip(new Tooltip("Experimental: presses Enter once for this notice. Other program messages stay on screen."));
        autoResetTypingErrors=new CheckBox("Automatically reset local input errors");
        autoResetTypingErrors.setId("prefs-auto-reset-typing-errors");
        autoResetTypingErrors.setSelected(workspace.autoResetTypingErrors());
        autoResetTypingErrors.setTooltip(new Tooltip("Recovers from local input errors, including Backspace at a field boundary. A failed paste stops at its first rejected character. Host errors aren't reset."));
        clickableFunctionKeys=new CheckBox("Clickable function-key labels (experimental)");
        clickableFunctionKeys.setId("prefs-clickable-function-keys");
        clickableFunctionKeys.setSelected(workspace.clickableFunctionKeys());
        clickableFunctionKeys.setTooltip(new Tooltip("Click an outlined F1-F24 label in the active terminal to send that host key. Drag to select text instead."));
        acsStylePaste=new CheckBox("Use ACS-style paste");
        acsStylePaste.setId("prefs-acs-style-paste");
        acsStylePaste.setSelected(workspace.acsStylePaste());
        acsStylePaste.setTooltip(new Tooltip("Overlay clipboard rows onto visible input fields. Text can skip protected cells on the same row."));
        keyboardBuffering.setId("prefs-keyboard-buffering");
        keyboardBuffering.setSelected(workspace.keyboardBuffering());
        keyboardBuffering.setAccessibleHelp("Keep typing while the host is busy. Clipboard pastes are not buffered.");
        keyboardBuffering.setTooltip(new Tooltip(keyboardBuffering.getAccessibleHelp()));
        doubleClickEnter.setId("prefs-double-click-enter");
        doubleClickEnter.setSelected(workspace.doubleClickEnter());
        doubleClickEnter.setAccessibleHelp("Move the cursor and send Enter when the host is ready. Function-key buttons keep their own action.");
        doubleClickEnter.setTooltip(new Tooltip(doubleClickEnter.getAccessibleHelp()));
        window=new CheckBox("Show a border around the Fish window"); window.setSelected(a.windowOutline());
        pane=new CheckBox("Outline the pane you're using"); pane.setSelected(a.outline());
        tint=new CheckBox("Tint the background of the pane you're using"); tint.setSelected(workspace.highlightActive());
        reducedMotion=new CheckBox("Reduce animations in Fish"); reducedMotion.setSelected(a.reducedMotion());
        reducedMotion.setTooltip(new Tooltip("Skips in-window transitions and pauses animated terminal text effects."));
        checkUpdates=new CheckBox("Check for updates when Fish opens"); checkUpdates.setSelected(workspace.updateSettings().startup());
        startupPatches=new CheckBox("Include patch updates in startup checks");
        startupPatches.setSelected(workspace.updateSettings().startupPatches());
        startupPatches.disableProperty().bind(checkUpdates.selectedProperty().not());
        updateChannel.setValue(workspace.updateSettings().channel());
        updateChannel.valueProperty().addListener((o,old,value) -> { if (value!=null) edited(false); });

        keyboard=new KeyboardEditor(workspace);
        profiles=new ProfilesEditor(workspace,workspace.active()==null ? workspace.lastProfile() : workspace.active().profile(),true,this::closeSettings);
        theme.setCellFactory(list -> new ListCell<>() {
            private final javafx.css.PseudoClass groupStart=javafx.css.PseudoClass.getPseudoClass("theme-group-start");
            @Override protected void updateItem(Object item,boolean empty) {
                super.updateItem(item,empty);
                pseudoClassStateChanged(groupStart,!empty && item==AppTheme.Graphite);
                setText(empty ? null : item.toString());
            }
        });
        theme.setVisibleRowCount(10);
        theme.setTooltip(new Tooltip("System follows Windows. Light and Dark stay the same when Windows changes."));
        loadThemes();
        flatThemes.addAll(a.flatThemes());
        syncGradientCheck();
        gradients.setTooltip(new Tooltip("Use subtle surface gradients across built-in app themes. Terminal ink stays unchanged."));
        gradients.setOnAction(e -> {
            if (theme.getValue() instanceof AppTheme) {
                flatThemes.clear();
                if (!gradients.isSelected()) flatThemes.addAll(EnumSet.allOf(AppTheme.class));
                edited(false);
            }
        });
        configureColorControls();

        loadPalette(a.terminalPalette());
        palette.valueProperty().addListener((obs,oldV,newV) -> {
            if (!loading && newV!=null) {
                if (CUSTOM_COLOR.equals(newV)) {
                    if (defaultCustomColor==null)
                        defaultCustomColor=Profile.formatCustomColor(HostPalette.primaryPreviewRgb(
                                oldV==null ? workspace.appearanceSettings().terminalPalette() : oldV));
                    showPrimaryColor.setSelected(true);
                } else {
                    showPrimaryColor.setSelected(false);
                }
                syncPrimaryColor();
                edited(false);
                refreshColorControls();
                workspace.tutorialAction("appearance-palette");
            }
        });
        primaryColor.hue.pressedProperty().addListener((o,was,pressed) -> {
            if (!pressed && editPending && !loading) apply();
        });
        theme.valueProperty().addListener((obs,oldV,newV) -> {
            if (!loading && newV!=null) {
                paletteEnabled();
                syncGradientCheck();
                edited(false);
                syncPrimaryColor();
                refreshColorControls();
                workspace.tutorialAction("appearance-theme");
            }
        });
        cursorStyle.valueProperty().addListener((obs,oldV,newV) -> { if (!loading && newV!=null) edited(false); });
        faintCursor.setOnAction(e -> edited(false));

        List<String> families=new ArrayList<>();
        families.add("Automatic");
        families.addAll(TerminalFonts.installed());
        family.setItems(FXCollections.observableArrayList(families));
        family.setValue(a.font().family());
        fontPath.setText(a.font().file());
        family.valueProperty().addListener((obs,oldV,newV) -> { if (!loading && newV!=null) { edited(false); workspace.tutorialAction("appearance-font"); } });

        Appearance.PaneInfo i=a.info();
        String[] names={"Show pane header","Profile name","Connection status","Host address","Requested device name",
                "Show pane footer","Connection and input status","Screen rows and columns","Cursor row and column","Insert mode","Assigned device name"};
        boolean[] flags={i.header(),i.profile(),i.connection(),i.host(),i.device(),i.footer(),i.status(),i.dimensions(),i.cursor(),i.insert(),i.footerDevice()};
        for (int n=0;n<names.length;n++) {
            CheckBox cb=new CheckBox(names[n]);
            cb.setSelected(flags[n]);
            info.add(cb);
        }
        info.get(0).selectedProperty().addListener((o,oldV,newV) -> { if (!loading) workspace.tutorialAction("appearance-header"); });
        info.get(5).selectedProperty().addListener((o,oldV,newV) -> { if (!loading) workspace.tutorialAction("appearance-footer"); });

        addTopics("Appearance",appearanceTopics());
        addPage("Profiles",profiles,false);
        shortcuts=new DesktopShortcutForm(workspace);
        addPage("Shortcuts",shortcuts,true);
        targets.put("shortcut-name",shortcuts.name);
        targets.put("shortcut-create",shortcuts.create);
        targets.put("shortcut-status",shortcuts.status);
        targets.put("shortcut-autostart",shortcuts.autostart);
        targets.put("shortcut-list",shortcuts.list);
        targets.put("shortcut-sign-in",shortcuts.signIn);
        addPage("Keyboard Shortcuts",keyboard,true);
        addTopics("General",generalTopics());
        addTopics("Updates",updateTopics());

        navigation.getStyleClass().add("fish-sidebar");
        navigation.getSelectionModel().setSelectionMode(SelectionMode.SINGLE);
        navigation.setFixedCellSize(40);
        navigation.setMinWidth(184);
        navigation.setPrefWidth(192);
        navigation.setAccessibleText("Settings categories");
        navigation.setCellFactory(l -> new ListCell<>() {
            @Override protected void updateItem(String item,boolean empty) {
                super.updateItem(item,empty);
                setText(empty ? null : categoryLabel(item));
                setGraphic(empty || item==null ? null : Ui.icon(switch(item) {
                    case "Appearance" -> "display"; case "Profiles" -> "layers"; case "Keyboard Shortcuts" -> "keyboard";
                    case "Shortcuts" -> "connect"; case "General" -> "gear"; default -> "refresh";
                },ColorRole.TEXT));
                setGraphicTextGap(12);
            }
        });
        navigation.getSelectionModel().selectedItemProperty().addListener((obs,oldV,newV) -> {
            if (newV==null) return;
            TopicPage topicPage=topicPages.get(newV);
            if (topicPage!=null) topicPage.showOverview(false);
            pageMap.forEach((k,node) -> { boolean match=k.equals(newV); node.setVisible(match); node.setManaged(match); });
            Node activePage=pageMap.get(newV);
            if (oldV!=null && activePage!=null) Ui.animateSubtle(activePage,0.65,0.0,75);
            if (newV.equals("Updates")) workspace.updateController().ensureCheck();
            workspace.tutorialAction("settings-"+newV);
            workspace.tutorialChanged();
        });

        retryButton=Ui.button("Retry",() -> { saveFailure=""; apply(); });
        reloadButton=Ui.button("Reload saved values",this::reload);

        Ui.role(error,"muted");
        error.setAccessibleText("Settings save status");
        error.setWrapText(true);
        error.setMaxWidth(Double.MAX_VALUE);
        HBox status=new HBox(8,Ui.icon("check",ColorRole.MUTED),error);
        status.setAlignment(Pos.CENTER_LEFT);
        VBox footer=new VBox(6,status,reloadButton,retryButton);
        footer.getStyleClass().add("fish-settings-footer");

        VBox rail=new VBox(navigation,footer);
        rail.setMinWidth(192); rail.setPrefWidth(192); rail.setMaxWidth(192);
        VBox.setVgrow(navigation,Priority.ALWAYS);
        BorderPane content=new BorderPane();
        content.getStyleClass().add("fish-settings");
        content.setLeft(rail);
        content.setCenter(pages);

        Ui.decorateSettings(dialog,content,rail,this::closeSettings,980,714);
        dialog.setMinWidth(760);
        dialog.setMinHeight(540);
        dialog.setOnShown(e -> { navigation.requestFocus(); workspace.tutorialChanged(); });

        saved=draft();
        baseline=currentShared();

        startup.selectedProperty().addListener((o,oldV,newV) -> {
            if (!loading) { edited(false); workspace.tutorialAction("startup-changed"); }
        });
        for (CheckBox cb:List.of(skipQueueNotice,autoResetTypingErrors,clickableFunctionKeys,acsStylePaste,keyboardBuffering,doubleClickEnter,window,pane,tint,reducedMotion,checkUpdates,startupPatches)) {
            cb.selectedProperty().addListener((o,oldV,newV) -> edited(false));
        }
        for (int idx=0;idx<info.size();idx++) {
            CheckBox cb=info.get(idx);
            cb.selectedProperty().addListener((o,oldV,newV) -> edited(false));
        }
        fontPath.textProperty().addListener((o,oldV,newV) -> edited(true));
        keyboard.setOnDraftChanged(() -> edited(true));
        profiles.setOnDraftChanged(() -> {
            refresh();
            if (profiles.failedSave()) closeRequested=false;
            if (closeRequested && !saving && !profiles.saving()) Ui.runLater(() -> {
                if (closeRequested && !ended) closeSettings();
            });
        });

        select(category);
        paletteEnabled();
        refresh();
    }

    public Stage dialog() { return dialog; }
    void shortcutWindow(Workspace source) { shortcuts.window(source); }
    public boolean ended() { return ended; }
    public void focus() { navigation.requestFocus(); }
    public ListView<String> navigationList() { return navigation; }
    public ComboBox<Object> themeCombo() { return theme; }
    public ComboBox<String> paletteCombo() { return palette; }
    public Slider primaryHue() { return primaryColor.hue; }
    public TextField primaryHex() { return primaryColor.hex; }
    public ComboBox<Appearance.CursorStyle> cursorStyleCombo() { return cursorStyle; }
    public ComboBox<String> familyCombo() { return family; }
    public TextField fontPathField() { return fontPath; }
    public CheckBox startupCheck() { return startup; }
    public CheckBox windowOutlineCheck() { return window; }
    public CheckBox paneOutlineCheck() { return pane; }
    public CheckBox tintCheck() { return tint; }
    public CheckBox reducedMotionCheck() { return reducedMotion; }
    public CheckBox gradientCheck() { return gradients; }
    static String categoryLabel(String category) { return "Shortcuts".equals(category) ? "Desktop Shortcuts" : category; }
    public Label errorLabel() { return error; }
    public Button reloadButton() { return reloadButton; }
    public Button retryButton() { return retryButton; }
    public boolean hasConflict() { return conflict; }
    public String validationError() { return validation; }

    public void closeSettings() {
        if (!workspace.closing() && !requestClose()) return;
        forceDispose();
    }

    public void forceDispose() {
        if (ended) return;
        ended=true;
        edits.stop();
        writes.stop();
        editPending=false;
        workspace.updateController().detach(dialog);
        profiles.discard();
        dialog.close();
        workspace.preferencesClosed(this);
    }

    void syncProfiles() {
        if (syncing || applying || saved==null) return;
        syncing=true;
        try {
            profiles.rebaseDisplay();
        } finally { syncing=false; }
    }

    public boolean saving() { return saving || unsaved && saveFailure.isEmpty() || editPending || profiles.saving(); }
    public boolean customPalette() { return theme.getValue() instanceof ColorTheme; }
    public String category() { return navigation.getSelectionModel().getSelectedItem(); }

    public void select(String category) {
        String name=switch (category) {
            case "Terminal","Panes" -> "Appearance";
            case "Keyboard" -> "Keyboard Shortcuts";
            case "Desktop Shortcuts" -> "Shortcuts";
            case "Check for updates" -> "Updates";
            default -> category;
        };
        if (CATEGORIES.contains(name)) navigation.getSelectionModel().select(name);
        else navigation.getSelectionModel().selectFirst();
        if ("Terminal".equals(category)) openTopic("Appearance","Font and cursor");
        if ("Panes".equals(category)) openTopic("Appearance","Panes and motion");
        if ("Check for updates".equals(category)) openTopic("Updates","Release channel");
    }

    void openTopic(String category,String topic) {
        navigation.getSelectionModel().select(category);
        TopicPage page=topicPages.get(category);
        if (page!=null) page.showTopic(topic);
    }

    public Node tutorialTarget(String control) {
        if (control.startsWith("keyboard-")) {
            Node target=keyboard.tutorialTarget(control.substring(9));
            scrollIntoView(target);
            return target;
        }
        Node resolved=control.equals("apply") ? error : targets.getOrDefault(control,navigation);
        TopicPage page=topicPages.get(category());
        if (page!=null) page.reveal(resolved);
        if (resolved==primaryColor.hue && !showPrimaryColor.isDisabled()) showPrimaryColor.setSelected(true);
        if (resolved.getScene()!=null) resolved.getScene().getRoot().layout();
        scrollIntoView(resolved);
        return resolved;
    }

    Node tutorialCategory(String category) {
        for (Node node:navigation.lookupAll(".list-cell"))
            if (node instanceof ListCell<?> cell && !cell.isEmpty() && category.equals(cell.getItem()))
                return cell;
        return navigation;
    }

    private static void scrollIntoView(Node target) {
        if (target==null) return;
        for (Node cur=target.getParent();cur!=null;cur=cur.getParent()) {
            if (cur instanceof ScrollPane sp && sp.getContent() instanceof Region content) {
                sp.applyCss();
                sp.layout();
                double contentH=content.getBoundsInLocal().getHeight();
                double viewportH=sp.getViewportBounds().getHeight();
                if (contentH>viewportH+1.0 && target.getScene()!=null) {
                    javafx.geometry.Bounds sceneBounds=target.localToScene(target.getBoundsInLocal());
                    javafx.geometry.Bounds inContent=content.sceneToLocal(sceneBounds);
                    if (inContent!=null) {
                        double maxScroll=contentH-viewportH;
                        double curTop=sp.getVvalue()*maxScroll;
                        double minY=inContent.getMinY(),maxY=inContent.getMaxY();
                        double nextTop=curTop;
                        if (minY<curTop+8.0) nextTop=Math.max(0.0,minY-12.0);
                        else if (maxY>curTop+viewportH-8.0) nextTop=Math.min(maxScroll,maxY-viewportH+16.0);
                        if (Math.abs(nextTop-curTop)>0.5) {
                            sp.setVvalue(Math.max(0.0,Math.min(1.0,nextTop/maxScroll)));
                            sp.layout();
                        }
                    }
                }
                break;
            }
        }
    }

    static javafx.collections.ObservableList<String> paletteOptions(boolean inherit) {
        List<String> items=new ArrayList<>(Profile.THEMES);
        if (inherit) items.addFirst(Profile.INHERIT_PALETTE);
        items.add(CUSTOM_COLOR);
        return FXCollections.observableArrayList(items);
    }

    private String effectivePaletteValue() {
        return CUSTOM_COLOR.equals(palette.getValue()) ? defaultCustomColor : palette.getValue();
    }

    private static Region colorSwatch(int rgb,double size) {
        Region dot=new Region();
        dot.setMinSize(size,size);
        dot.setPrefSize(size,size);
        dot.setMaxSize(size,size);
        String border=Ui.theme().dark ? "rgba(255,255,255,0.26)" : "rgba(0,0,0,0.22)";
        dot.setStyle(String.format(Locale.ROOT,
                "-fx-background-color: #%06X; -fx-background-radius: 3px; -fx-border-color: %s; -fx-border-radius: 3px; -fx-border-width: 1px;",
                rgb&0xffffff,border));
        return dot;
    }

    static ListCell<String> newPaletteCell() {
        return new ListCell<>() {
            @Override protected void updateItem(String item,boolean empty) {
                super.updateItem(item,empty);
                if (empty || item==null) { setText(null); setGraphic(null); return; }
                boolean inherited=Profile.INHERIT_PALETTE.equals(item);
                setText(paletteLabel(item));
                setGraphic(inherited || CUSTOM_COLOR.equals(item) ? null : colorSwatch(HostPalette.primaryPreviewRgb(item),11));
                setGraphicTextGap(8);
            }
        };
    }

    static String paletteLabel(String palette) {
        return switch (palette) {
            case Profile.INHERIT_PALETTE -> "Use default";
            case "Phosphor" -> "Classic green";
            case "Cool" -> "Muted teal";
            case "Warm" -> "Yellow-green";
            case "Amber" -> "Soft orange";
            case "Ice" -> "Sky blue";
            case "Orchid" -> "Purple";
            case "Rose" -> "Pink";
            case "OLED amber" -> "Golden orange";
            case "Azure vivid" -> "Vivid blue";
            case "Crimson vivid" -> "Vivid red";
            default -> palette;
        };
    }

    private void configureColorControls() {
        palette.setItems(paletteOptions(false));
        palette.setCellFactory(lv -> newPaletteCell());
        palette.setButtonCell(newPaletteCell());

        palettePreviewStrip.setAlignment(Pos.CENTER_LEFT);
        palettePreviewStrip.setPadding(new Insets(4,10,4,10));
        palettePreviewStrip.getChildren().setAll(palettePreviewSamples);
    }

    private void refreshColorControls() {
        palette.setButtonCell(newPaletteCell());
        refreshInkPreview();
    }

    private void primaryChanged(String hex) {
        if (loading) return;
        defaultCustomColor=hex;
        if (!CUSTOM_COLOR.equals(palette.getValue())) {
            loading=true;
            try { palette.setValue(CUSTOM_COLOR); }
            finally { loading=false; }
        }
        refreshInkPreview();
        workspace.tutorialAction("appearance-palette");
        edited(primaryColor.hue.isPressed());
    }

    private void refreshInkPreview() {
        String effective=effectivePaletteValue();

        java.awt.Color[] slots=HostPalette.colors(effective);
        int bgRgb=Ui.color(ColorRole.HOST_0).getRGB()&0xffffff;
        int borderRgb=Ui.color(ColorRole.DIVIDER).getRGB()&0xffffff;
        palettePreviewStrip.setStyle(String.format(Locale.ROOT,
                "-fx-background-color: #%06X; -fx-background-radius: 5px; -fx-border-color: #%06X; -fx-border-radius: 5px; -fx-border-width: 1px;",
                bgRgb,borderRgb));
        int[] sampleSlots={2,1,3,6,4};
        for (int i=0;i<sampleSlots.length;i++) {
            int sampleRgb=slots[sampleSlots[i]].getRGB()&0xffffff;
            palettePreviewSamples[i].setStyle(String.format(Locale.ROOT,
                    "-fx-font-family: 'Consolas'; -fx-font-size: 11.5px; -fx-font-weight: bold; -fx-text-fill: #%06X;",
                    sampleRgb));
        }
    }

    private void loadPalette(String value) {
        defaultCustomColor=Profile.isCustomColor(value) ? value : null;
        palette.setValue(defaultCustomColor==null ? value : CUSTOM_COLOR);
        syncPrimaryColor();
        refreshColorControls();
    }

    private void syncPrimaryColor() {
        String effective=effectivePaletteValue();
        primaryColor.setColor(Profile.isCustomColor(effective) ? effective : Profile.formatCustomColor(HostPalette.primaryPreviewRgb(effective)));
    }

    private void paletteEnabled() {
        boolean isCustom=theme.getValue() instanceof ColorTheme;
        palette.setDisable(isCustom);
        showPrimaryColor.setDisable(isCustom);
        primaryColor.setDisable(isCustom);
        primaryColor.hex.setDisable(isCustom);
        profiles.setPaletteAvailability(isCustom);
        palettePreviewStrip.setOpacity(isCustom ? 0.55 : 1.0);
        paletteStatus.setText(isCustom ? "This custom app theme supplies terminal colors. Choose a built-in app theme to use terminal palettes." : "");
        paletteStatus.setVisible(isCustom);
        paletteStatus.setManaged(isCustom);
    }

    private void syncGradientCheck() {
        boolean builtin=theme.getValue() instanceof AppTheme;
        gradients.setDisable(!builtin);
        gradients.setSelected(builtin ? !flatThemes.contains(theme.getValue()) : flatThemes.size()!=AppTheme.values().length);
    }

    private void addPage(String name,Region body,boolean scroll) {
        BorderPane page=new BorderPane();
        Label heading=new Label(categoryLabel(name));
        heading.getStyleClass().add("fish-page-heading");
        heading.setMaxWidth(Double.MAX_VALUE);
        page.setTop(heading);
        body.getStyleClass().add("fish-settings-body");
        if (scroll) {
            page.setCenter(scroller(body));
        } else {
            page.setCenter(body);
        }
        pageMap.put(name,page);
        pages.getChildren().add(page);
    }

    private record Topic(String title,String summary,Region body,boolean scroll) {
        Topic(String title,String summary,Region body) { this(title,summary,body,true); }
    }

    private void addTopics(String category,List<Topic> topics) {
        TopicPage page=new TopicPage(category,topics);
        topicPages.put(category,page);
        pageMap.put(category,page);
        pages.getChildren().add(page);
    }

    private static final class TopicButton extends Button {
        private static final PseudoClass KEYBOARD_FOCUS=PseudoClass.getPseudoClass("topic-keyboard-focus");

        TopicButton(String text) {
            super(text);
            setMnemonicParsing(false);
            addEventFilter(MouseEvent.MOUSE_PRESSED,e -> keyboardFocus(false));
            addEventFilter(KeyEvent.KEY_PRESSED,e -> {
                if (e.getCode()==KeyCode.SPACE || e.getCode()==KeyCode.ENTER) keyboardFocus(true);
            });
            focusedProperty().addListener((o,old,focused) -> { if (!focused) keyboardFocus(false); });
        }

        private boolean keyboardFocus() { return isFocusVisible() || getPseudoClassStates().contains(KEYBOARD_FOCUS); }
        private void keyboardFocus(boolean value) { pseudoClassStateChanged(KEYBOARD_FOCUS,value); }

        void restoreFocus(boolean keyboard) {
            // Programmatic focus moves clear JavaFX's native focus-visible state.
            requestFocus();
            keyboardFocus(keyboard);
        }
    }

    private final class TopicPage extends BorderPane {
        private final StackPane content=new StackPane();
        private final VBox overview=new VBox(2);
        private final Label title=new Label(), crumb=new Label();
        private final TopicButton back;
        private final HBox breadcrumb;
        private final Map<String,Node> views=new LinkedHashMap<>();
        private final Map<String,TopicButton> links=new LinkedHashMap<>();
        private String active;

        TopicPage(String category,List<Topic> topics) {
            title.setText(categoryLabel(category));
            title.getStyleClass().add("fish-page-heading");
            back=new TopicButton("Back to "+categoryLabel(category));
            back.setOnAction(e -> showOverview(true));
            back.getStyleClass().add("fish-settings-back");
            back.setGraphic(Ui.icon("back",ColorRole.FOCUS));
            crumb.getStyleClass().add("fish-settings-current");
            breadcrumb=new HBox(8,back,new Label("\u203a"),crumb);
            breadcrumb.setAlignment(Pos.CENTER_LEFT);
            breadcrumb.getStyleClass().add("fish-settings-breadcrumb");
            setTop(new VBox(title,breadcrumb));
            setCenter(content);
            overview.getStyleClass().add("fish-topic-list");
            content.getChildren().add(scroller(overview));
            overview.getChildren().add(topicDivider());
            for (Topic topic:topics) {
                TopicButton link=new TopicButton("");
                link.setOnAction(e -> {
                    boolean keyboard=link.keyboardFocus();
                    showTopic(topic.title());
                    back.restoreFocus(keyboard);
                });
                link.setAccessibleText(topic.title()+". "+topic.summary());
                link.getStyleClass().add("fish-topic-link");
                link.setMaxWidth(Double.MAX_VALUE);
                link.setPrefHeight(58);
                link.setMaxHeight(58);
                Label label=section(topic.title());
                label.getStyleClass().add("fish-topic-title");
                Label summary=note(topic.summary());
                summary.getStyleClass().add("fish-topic-summary");
                VBox labels=new VBox(3,label,summary);
                labels.setAlignment(Pos.CENTER_LEFT);
                labels.setMinWidth(0);
                HBox.setHgrow(labels,Priority.ALWAYS);
                HBox graphic=new HBox(14,labels,Ui.icon("right",ColorRole.FOCUS));
                graphic.setAlignment(Pos.CENTER_LEFT);
                graphic.prefWidthProperty().bind(javafx.beans.binding.Bindings.createDoubleBinding(
                        () -> Math.max(0,link.getWidth()-link.getInsets().getLeft()-link.getInsets().getRight()),
                        link.widthProperty(),link.insetsProperty()));
                link.setGraphic(graphic);
                links.put(topic.title(),link);
                overview.getChildren().addAll(link,topicDivider());
                topic.body().getStyleClass().add("fish-settings-body");
                topic.body().setMaxWidth(638);
                Node pane=topic.scroll() ? scroller(topic.body()) : topic.body();
                StackPane.setAlignment(pane,Pos.TOP_LEFT);
                views.put(topic.title(),pane);
                content.getChildren().add(pane);
            }
            showOverview(false);
        }

        private Separator topicDivider() {
            Separator divider=new Separator();
            divider.setMouseTransparent(true);
            VBox.setMargin(divider,new Insets(0,6,0,6));
            return divider;
        }

        private void showOverview(boolean restoreFocus) {
            TopicButton origin=links.get(active);
            boolean keyboard=back.keyboardFocus();
            active=null;
            sync();
            if (restoreFocus && origin!=null) origin.restoreFocus(keyboard);
        }

        private void showTopic(String name) {
            if (!views.containsKey(name) || name.equals(active)) return;
            active=name;
            crumb.setText(name);
            sync();
        }

        private void sync() {
            setShown(title,active==null);
            setShown(breadcrumb,active!=null);
            setShown(content.getChildren().getFirst(),active==null);
            views.forEach((name,view) -> setShown(view,name.equals(active)));
        }

        private void reveal(Node target) {
            for (Node node=target;node!=null;node=node.getParent()) {
                for (var entry:views.entrySet()) if (node==entry.getValue() ||
                        entry.getValue() instanceof ScrollPane scroll && node==scroll.getContent()) {
                    showTopic(entry.getKey());
                    return;
                }
            }
        }
    }

    private static void setShown(Node node,boolean shown) { node.setVisible(shown); node.setManaged(shown); }

    private static ScrollPane scroller(Region body) {
        ScrollPane pane=new ScrollPane(body);
        pane.setFitToWidth(true);
        pane.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        pane.addEventFilter(KeyEvent.KEY_RELEASED, e -> {
            if (e.getCode()!=KeyCode.TAB || pane.getScene()==null) return;
            Node focused=pane.getScene().getFocusOwner();
            if (focused!=null) scrollIntoView(focused);
        });
        return pane;
    }

    private List<Topic> appearanceTopics() {
        VBox windowLook=new VBox(), colors=new VBox(), font=new VBox(), panesLook=new VBox();
        for (ComboBox<?> cb:List.of(theme,palette,cursorStyle,family)) cb.setMaxWidth(Double.MAX_VALUE);

        theme.setMinWidth(0);
        windowLook.getChildren().addAll(row("App theme",theme),toggleRow(gradients));
        palette.setTooltip(new Tooltip("Applies to profiles set to Use default. Profile overrides stay the same."));
        palette.setMinWidth(0);
        HBox.setHgrow(palette,Priority.ALWAYS);
        showPrimaryColor.setId("prefs-edit-terminal-color");
        showPrimaryColor.setAccessibleText("Edit custom terminal color");
        showPrimaryColor.setTooltip(new Tooltip("Show or hide the custom terminal color controls."));
        showPrimaryColor.setMinWidth(Region.USE_PREF_SIZE);
        HBox paletteRow=new HBox(8,palette,showPrimaryColor);
        paletteRow.setAlignment(Pos.CENTER_LEFT);
        colors.getChildren().add(rowNode("Default terminal color",paletteRow,palette));
        primaryColor.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(primaryColor,Priority.ALWAYS);
        HBox colorInputs=new HBox(8,primaryColor,primaryColor.hex);
        colorInputs.setAlignment(Pos.CENTER_LEFT);
        HBox colorInput=rowNode("Primary color",colorInputs,primaryColor.hue);
        colorInput.setId("prefs-primary-color-editor");
        colorInput.visibleProperty().bind(showPrimaryColor.selectedProperty().and(showPrimaryColor.disabledProperty().not()));
        colorInput.managedProperty().bind(colorInput.visibleProperty());
        HBox colorPreview=rowNode("Terminal preview",palettePreviewStrip,palettePreviewStrip);
        colors.getChildren().addAll(colorInput,colorPreview,paletteStatus);
        cursorStyle.setTooltip(new Tooltip("Replace mode uses an underline or outline; Insert fills the cell. Filled uses a block in both modes."));

        targets.put("theme",theme); targets.put("palette",palette); targets.put("primary-color",primaryColor.hue);

        font.getChildren().addAll(row("Fixed-width font",family),row("Cursor style",cursorStyle),toggleRow(faintCursor));
        targets.put("font",family);

        fontPath.setAccessibleText("Local custom TTF or OTF font path");
        fontPath.setPromptText("Optional .ttf or .otf path");
        HBox.setHgrow(fontPath,Priority.ALWAYS);
        Button browse=Ui.button("Browse...",() -> {
            FileChooser chooser=new FileChooser();
            chooser.setTitle("Choose terminal font");
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Local monospaced fonts (*.ttf, *.otf)","*.ttf","*.otf"));
            File chosen=chooser.showOpenDialog(dialog);
            if (chosen!=null) fontPath.setText(chosen.getAbsolutePath());
        });
        font.getChildren().add(rowNode("Custom font file",new HBox(8,fontPath,browse),fontPath));

        Label preview=new Label("Aa 0O 1Il | 0123456789 [] {} @ #");
        preview.setStyle("-fx-font-family: 'Consolas'; -fx-font-size: 15px;");
        Button checkFont=Ui.button("Check font",() -> {
            try {
                Font resolved=TerminalFonts.resolve(fontChoice());
                TerminalFonts.validate(resolved,workspace.profileList());
                preview.setStyle("-fx-font-family: '"+resolved.getFamily()+"'; -fx-font-size: 15px;");
                fontStatus.setText(""); fontStatus.setVisible(false); fontStatus.setManaged(false);
                Ui.markInvalid(fontPath,false);
            } catch (IOException | IllegalArgumentException e) {
                fontStatus.setText(e.getMessage());
                fontStatus.setTooltip(new Tooltip(e.getMessage()));
                fontStatus.setVisible(true); fontStatus.setManaged(true);
                Ui.markInvalid(fontPath,true);
            }
        });
        HBox sample=new HBox(10,preview,checkFont);
        sample.setAlignment(Pos.CENTER_LEFT);
        preview.setMinWidth(0);
        preview.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(preview,Priority.ALWAYS);
        checkFont.setMinWidth(Region.USE_PREF_SIZE);
        font.getChildren().add(rowNode("Preview",sample,checkFont));
        Ui.role(fontStatus,"error");
        fontStatus.setVisible(false); fontStatus.setManaged(false);
        font.getChildren().add(fontStatus);

        for (int group=0;group<2;group++) {
            int start=group*5;
            CheckBox visibility=info.get(start);
            VBox fields=new VBox(7);
            fields.getChildren().addAll(info.subList(start+1,group==1 ? 11 : 5));
            TitledPane disclosure=new TitledPane("Choose what to show",fields);
            disclosure.setAccessibleText((group==0 ? "Header" : "Footer")+" fields");
            disclosure.setExpanded(false); disclosure.setAnimated(false);
            disclosure.getStyleClass().add("fish-fields-disclosure");
            Runnable dependencies=() -> {
                for (int n=start+1;n<start+5;n++) info.get(n).setDisable(!info.get(start).isSelected());
                if (start==5) info.get(10).setDisable(!info.get(5).isSelected());
            };
            info.get(start).selectedProperty().addListener((o,a,b) -> dependencies.run());
            dependencies.run();
            VBox options=new VBox(toggleRow(visibility),disclosure);
            panesLook.getChildren().add(options);
        }
        targets.put("header",info.get(0)); targets.put("footer",info.get(5));
        panesLook.getChildren().addAll(toggleRow(window),toggleRow(pane),toggleRow(tint),toggleRow(reducedMotion));
        targets.put("outline",window);
        return List.of(new Topic("Window appearance","Choose the window theme and whether it uses gradients.",windowLook),
                new Topic("Terminal colors","Set the terminal colors inherited by profiles.",colors),
                new Topic("Font and cursor","Choose a font and how the terminal cursor behaves.",font),
                new Topic("Panes and motion","Decide which pane details and motion effects are visible.",panesLook));
    }

    private List<Topic> generalTopics() {
        VBox start=new VBox(), input=new VBox(), maintenance=new VBox(10);
        startupChoice.setMinWidth(0);
        startupChoice.setMaxWidth(Double.MAX_VALUE);
        start.getChildren().addAll(row("Default Fish shortcut",startupChoice),toggleRow(startup),toggleRow(skipQueueNotice));
        targets.put("startup-layout",startupChoice);
        targets.put("startup",startup);

        input.getChildren().addAll(toggleRow(keyboardBuffering),toggleRow(doubleClickEnter),toggleRow(autoResetTypingErrors),
                toggleRow(clickableFunctionKeys),toggleRow(acsStylePaste));

        Optional<Path> appImage=UserInstaller.currentAppImage();
        Path targetInstallDir=UserInstaller.defaultInstallDirectory();
        boolean alreadyInstalled=appImage.isPresent() && UserInstaller.isInstalledLocation(appImage.get());
        boolean alreadySystemInstalled=appImage.isPresent() && UserInstaller.isSystemInstalledLocation(appImage.get());
        Label installStatus=note(appImage.isEmpty()
                ? "Development build"
                : alreadySystemInstalled
                ? "Installed for all users"
                : alreadyInstalled
                ? "Installed for this account"
                : "Portable copy");
        CheckBox desktopLink=new CheckBox("Also create a Desktop shortcut");
        Label installFeedback=note("");
        installFeedback.setVisible(false); installFeedback.setManaged(false);
        Button installBtn=Ui.button(alreadySystemInstalled ? "Installed for all users"
                : alreadyInstalled ? "Installed for this account" : "Install for my account...",() -> {});
        installBtn.setId("prefs-install-user");
        installBtn.setGraphic(Ui.icon("install"));
        installBtn.setDisable(appImage.isEmpty() || alreadyInstalled || alreadySystemInstalled);
        installBtn.setOnAction(e -> {
            if (appImage.isEmpty()) return;
            installBtn.setDisable(true);
            installFeedback.setText("Installing Fish into "+targetInstallDir+"...");
            Ui.role(installFeedback,"muted");
            installFeedback.setVisible(true); installFeedback.setManaged(true);
            boolean makeDesktop=desktopLink.isSelected();
            CompletableFuture.supplyAsync(() -> {
                try { return UserInstaller.install(appImage.get(),targetInstallDir,true,makeDesktop,true); }
                catch (IOException ex) { throw new java.io.UncheckedIOException(ex); }
            }).whenComplete((installedExe,err) -> Ui.runLater(() -> {
                if (err!=null) {
                    Throwable cause=err.getCause()!=null ? err.getCause() : err;
                    if (cause instanceof java.io.UncheckedIOException uio && uio.getCause()!=null) cause=uio.getCause();
                    Ui.role(installFeedback,"error");
                    installFeedback.setText("Install failed: "+(cause.getMessage()==null ? cause.toString() : cause.getMessage()));
                    installBtn.setDisable(false);
                } else {
                    Ui.role(installFeedback,"muted");
                    installFeedback.setText("Installed at "+installedExe+" (Start Menu shortcut and Windows Installed Apps entry updated).");
                }
            }));
        });
        maintenance.getChildren().add(new VBox(settingRow(section("Install Fish"),installBtn),
                actionNote(installStatus,desktopLink),installFeedback));

        Label kioskNote=note("Only desktop shortcuts can open Fish. Panes and settings are locked.");
        Button kioskToggle=Ui.button("",() -> {});
        kioskToggle.setId("prefs-kiosk-toggle");
        Button personal=Ui.button("Enter Personal Kiosk Mode",() -> {
            if (!workspace.enterPersonalKiosk() && dialog.isShowing())
                Ui.error(dialog,"Personal Kiosk Mode is unavailable while settings are saving or administrator kiosk is enabled.");
        });
        personal.setId("prefs-personal-kiosk");
        personal.setTooltip(new Tooltip("Locks this window's controls until you exit from the Edit menu. Does not change Windows or file permissions."));
        personal.setVisible(false);
        personal.managedProperty().bind(personal.visibleProperty());
        PauseTransition hold=new PauseTransition(Duration.seconds(3));
        final boolean[] revealedByPress={false};
        hold.setOnFinished(e -> {
            if (!kioskToggle.isArmed() || workspace.kioskActive()) return;
            revealedByPress[0]=true;
            personal.setVisible(true);
        });
        kioskToggle.armedProperty().addListener((o,old,armed) -> {
            hold.stop();
            if (armed) {
                if (!workspace.kioskActive() && !personal.isVisible()) hold.playFromStart();
            }
        });
        kioskToggle.addEventFilter(javafx.scene.input.MouseEvent.MOUSE_PRESSED,e -> revealedByPress[0]=false);
        kioskToggle.addEventFilter(javafx.scene.input.KeyEvent.KEY_PRESSED,e -> {
            if (!kioskToggle.isArmed()) revealedByPress[0]=false;
        });
        dialog.focusedProperty().addListener((o,old,focused) -> { if (!focused) hold.stop(); });
        dialog.showingProperty().addListener((o,old,showing) -> { if (!showing) hold.stop(); });
        Runnable syncKioskUi=() -> {
            boolean active=KioskMode.isEnabled();
            if (active) personal.setVisible(false);
            kioskToggle.setText(active ? "Disable Kiosk Mode (Administrator)..." : "Enable Kiosk Mode (Administrator)...");
        };
        syncKioskUi.run();
        kioskToggle.setOnAction(e -> {
            if (revealedByPress[0]) { revealedByPress[0]=false; return; }
            boolean target=!KioskMode.isEnabled();
            if (target) {
                String warning=workspace.savedLayouts().isEmpty()
                        ? "No workspace shortcuts exist yet. Enable kiosk mode anyway? Fish won't open normally."
                        : "Lock Fish to workspace shortcuts on this computer?";
                if (!Ui.confirm(dialog,warning,"Enable Kiosk Mode")) return;
                if (dirty()) persist();
            } else {
                if (!Ui.confirm(dialog,"Disable Kiosk mode on this computer (requires Administrator)?","Disable Kiosk Mode")) return;
            }
            try {
                if (!KioskMode.setEnabledWithAdmin(target)) {
                    Ui.error(dialog,"Kiosk mode was not changed. Administrator permission was cancelled or unavailable.");
                }
            } catch (IOException ex) {
                Ui.error(dialog,"Could not update Kiosk mode: "+ex.getMessage());
            }
            syncKioskUi.run();
        });
        targets.put("kiosk",kioskToggle);
        maintenance.getChildren().add(new VBox(settingRow(section("Kiosk mode"),kioskToggle),
                actionNote(kioskNote,personal)));
        maintenance.getChildren().add(settingRow(section("Reset this workspace"),
                Ui.button("Factory reset...",workspace::factoryDefaults)));
        return List.of(new Topic("When Fish opens","Choose a layout and how Fish restores its sessions.",start),
                new Topic("Terminal input","Control paste, local input errors, and clickable function keys.",input),
                new Topic("Workspace maintenance","Install Fish, set kiosk mode, or reset the workspace.",maintenance));
    }

    private List<Topic> updateTopics() {
        updateChannel.setMaxWidth(Double.MAX_VALUE);
        BorderPane releases=new BorderPane();
        Label hint=note("Manual checks always include patches in your selected channel.");
        VBox top=new VBox(4,row("Update channel",updateChannel),hint);
        releases.setTop(top);
        BorderPane.setMargin(top,new Insets(0,0,16,0));
        releases.setCenter(workspace.updateController().panel(dialog,() -> dirty() || saving() || profiles.dirty(),
                updateChannel::getValue));
        updateChannel.valueProperty().addListener((o,old,value) -> {
            if (!loading) workspace.updateController().refreshAvailability();
        });
        VBox startupChecks=new VBox(toggleRow(checkUpdates),toggleRow(startupPatches));
        return List.of(new Topic("Release channel","Choose eligible releases, check manually, and read release notes.",releases,false),
                new Topic("Startup checks","Choose when Fish looks for new releases and patches.",startupChecks));
    }

    private UpdateSettings updateChoices() {
        UpdateSettings policy=workspace.updateSettings();
        return new UpdateSettings(checkUpdates.isSelected(),updateChannel.getValue(),policy.ignoredVersion(),startupPatches.isSelected());
    }

    private static HBox row(String title,Control input) {
        return rowNode(title,input,input);
    }

    private static final int LEADER_GAP=10;

    private static HBox rowNode(String title,Node container,Node target) {
        Label label=new Label(title);
        label.setLabelFor(target);
        if (target.getAccessibleText()==null) target.setAccessibleText(title);
        label.setWrapText(true);
        HBox box=settingRow(label,container);
        if (container instanceof Region control) {
            control.prefWidthProperty().bind(javafx.beans.binding.Bindings.min(290,
                    javafx.beans.binding.Bindings.max(0,box.widthProperty().subtract(2*LEADER_GAP).multiply(.47))));
            control.setMaxWidth(Region.USE_PREF_SIZE);
        }
        return box;
    }

    private static HBox actionNote(Label note,Node action) {
        note.setMinWidth(0);
        note.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(note,Priority.ALWAYS);
        HBox box=new HBox(12,note,action);
        box.setAlignment(Pos.TOP_LEFT);
        return box;
    }

    private static HBox settingRow(Label label,Node control) {
        label.setMinWidth(0);
        Region leader=new Region();
        leader.getStyleClass().add("fish-setting-leader");
        leader.setMouseTransparent(true);
        leader.visibleProperty().bind(leader.widthProperty().greaterThanOrEqualTo(18));
        HBox.setHgrow(leader,Priority.ALWAYS);
        HBox box=new HBox(LEADER_GAP,label,leader,control);
        box.setAlignment(Pos.CENTER_LEFT);
        box.getStyleClass().add("fish-setting-row");
        return box;
    }

    private static HBox toggleRow(CheckBox input) {
        Label label=new Label(input.getText());
        label.setWrapText(true);
        label.setLabelFor(input);
        input.setAccessibleText(input.getText());
        input.setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
        input.getStyleClass().add("fish-setting-switch");
        label.disableProperty().bind(input.disabledProperty());
        label.setOnMouseClicked(e -> {
            if (e.getButton()==javafx.scene.input.MouseButton.PRIMARY && !input.isDisabled()) {
                input.requestFocus();
                input.fire();
            }
        });
        return settingRow(label,input);
    }
    static Label section(String name) {
        Label label=new Label(name);
        label.getStyleClass().add("fish-section-title");
        return label;
    }

    private static Label note(String value) {
        Label lbl=new Label(value);
        lbl.setWrapText(true);
        Ui.role(lbl,"muted");
        return lbl;
    }

    private void loadThemes() {
        List<Object> items=new ArrayList<>(List.of(AppTheme.System,AppTheme.Light,AppTheme.Charcoal));
        for (AppTheme named:AppTheme.values()) if (!items.contains(named)) items.add(named);
        items.addAll(workspace.appearanceSettings().themes());
        theme.setItems(FXCollections.observableArrayList(items));
        theme.setValue(workspace.appearanceSettings().custom().<Object>map(t -> t).orElse(Ui.selectedTheme()));
    }

    private Appearance.FontChoice fontChoice() {
        return new Appearance.FontChoice(Objects.toString(family.getValue(),"Automatic"),fontPath.getText().strip());
    }

    private UUID selectedStartupLayout() {
        StartupChoice choice=startupChoice.getValue();
        return choice==null ? null : choice.id();
    }

    private void loadStartupChoices(UUID selected) {
        List<StartupChoice> choices=new ArrayList<>();
        choices.add(new StartupChoice(null,"Restore the last session"));
        for (SavedLayout layout:workspace.savedLayouts())
            choices.add(new StartupChoice(layout.id(),"Open layout: "+layout.name()));
        StartupChoice choice=choices.stream().filter(c -> Objects.equals(c.id(),selected)).findFirst().orElse(null);
        if (choice==null) {
            choice=new StartupChoice(selected,"Layout unavailable (restore the last session)");
            choices.add(choice);
        }
        boolean wasLoading=loading;
        loading=true;
        try {
            if (!startupChoice.getItems().equals(choices)) startupChoice.getItems().setAll(choices);
            if (!Objects.equals(startupChoice.getValue(),choice)) startupChoice.setValue(choice);
        } finally { loading=wasLoading; }
    }

    private Draft draft() {
        return new Draft(startup.isSelected(),selectedStartupLayout(),skipQueueNotice.isSelected(),autoResetTypingErrors.isSelected(),clickableFunctionKeys.isSelected(),acsStylePaste.isSelected(),keyboardBuffering.isSelected(),doubleClickEnter.isSelected(),theme.getValue(),fontChoice(),window.isSelected(),pane.isSelected(),tint.isSelected(),reducedMotion.isSelected(),Set.copyOf(flatThemes),
                new Appearance.PaneInfo(info.get(0).isSelected(),info.get(5).isSelected(),info.get(1).isSelected(),info.get(2).isSelected(),
                        info.get(3).isSelected(),info.get(4).isSelected(),info.get(6).isSelected(),info.get(7).isSelected(),info.get(8).isSelected(),info.get(9).isSelected(),info.get(10).isSelected()),
                cursorStyle.getValue(),effectivePaletteValue(),faintCursor.isSelected(),
                updateChoices(),keyboard.draft());
    }

    private boolean dirty() {
        try { return unsaved || conflict || !draft().equals(saved); }
        catch (IllegalArgumentException e) { return true; }
    }

    private void edited(boolean typing) {
        if (saved==null || ended || loading || syncing || applying) return;
        if (typing) { editPending=true; edits.playFromStart(); refresh(); }
        else apply();
    }

    private void refresh() {
        if (saved==null) return;
        boolean showRetry=!saveFailure.isEmpty();
        retryButton.setVisible(showRetry); retryButton.setManaged(showRetry);
        boolean showReload=conflict || !validation.isEmpty();
        reloadButton.setVisible(showReload); reloadButton.setManaged(showReload);

        String text=!saveFailure.isEmpty() ? "Not saved: "+saveFailure : profiles.failedSave() ? "Profile not saved; use Retry in Profiles."
                : conflict ? "Changed elsewhere. Reload saved values to review; your edits are kept here."
                : !validation.isEmpty() ? "Not applied: "+validation : profiles.saving() ? "Saving profile..."
                : profiles.dirty() ? "Profile edits need review in Profiles."
                : saving || unsaved || editPending ? "Saving..." : "Saved";
        error.setText(text);
        error.setTooltip(new Tooltip(text));
        Ui.role(error,!saveFailure.isEmpty() || profiles.failedSave() || conflict || !validation.isEmpty() ? "error" : "muted");
        workspace.updateController().refreshAvailability();
        workspace.refreshActions();
    }

    public boolean apply() { return apply(false); }

    public boolean apply(boolean finish) {
        if (ended || applying) return false;
        edits.stop(); editPending=false;
        try {
            if (!Objects.equals(baseline,currentShared())) { conflict=true; refresh(); return false; }
            if (conflict) { refresh(); return false; }
            validation="";
            Appearance.FontChoice font=saved.font();
            try {
                font=fontChoice();
                if (!font.equals(saved.font())) {
                    Font resolved=TerminalFonts.resolve(font);
                    TerminalFonts.validate(resolved,workspace.profileList());
                }
                Ui.markInvalid(fontPath,false);
            } catch (IOException | IllegalArgumentException e) {
                validation=e.getMessage();
                font=saved.font();
                Ui.markInvalid(fontPath,true);
            }
            Map<String,String> keys=saved.keys();
            try { keys=keyboard.draft(); }
            catch (IllegalArgumentException e) { validation=e.getMessage(); }
            Draft next=new Draft(startup.isSelected(),selectedStartupLayout(),skipQueueNotice.isSelected(),autoResetTypingErrors.isSelected(),clickableFunctionKeys.isSelected(),acsStylePaste.isSelected(),keyboardBuffering.isSelected(),doubleClickEnter.isSelected(),theme.getValue(),font,window.isSelected(),pane.isSelected(),tint.isSelected(),reducedMotion.isSelected(),Set.copyOf(flatThemes),
                    new Appearance.PaneInfo(info.get(0).isSelected(),info.get(5).isSelected(),info.get(1).isSelected(),info.get(2).isSelected(),
                            info.get(3).isSelected(),info.get(4).isSelected(),info.get(6).isSelected(),info.get(7).isSelected(),info.get(8).isSelected(),info.get(9).isSelected(),info.get(10).isSelected()),
                    cursorStyle.getValue(),effectivePaletteValue(),faintCursor.isSelected(),
                    updateChoices(),keys);
            applying=true;
            if (!next.equals(saved)) {
                Appearance previous=workspace.appearanceSettings();
                Appearance value=new Appearance(next.pane(),next.window(),next.info(),next.font(),
                        next.theme() instanceof ColorTheme custom ? custom.name() : "",previous.themes(),previous.retiredShortcuts(),next.cursorStyle(),next.reducedMotion(),next.flatThemes(),next.terminalPalette(),next.faintCursor());
                workspace.beginSettings();
                try {
                    if (!next.keys().equals(saved.keys())) workspace.applyShortcuts(next.keys());
                    if (!value.equals(previous)) workspace.appearanceSettings(value);
                    if (next.theme() instanceof AppTheme app && (Ui.selectedTheme()!=app || Ui.customTheme())) workspace.applyTheme(app);
                    if (next.tint()!=workspace.highlightActive()) workspace.highlightActive(next.tint());
                    if (next.startup()!=workspace.connectOnStartup()) workspace.connectOnStartup(next.startup());
                    if (!Objects.equals(next.startupLayout(),workspace.startupLayout())) workspace.startupLayout(next.startupLayout());
                    if (next.skipQueueNotice()!=workspace.skipQueueNotice()) workspace.skipQueueNotice(next.skipQueueNotice());
                    if (next.autoResetTypingErrors()!=workspace.autoResetTypingErrors()) workspace.autoResetTypingErrors(next.autoResetTypingErrors());
                    workspace.clickableFunctionKeys(next.clickableFunctionKeys());
                    workspace.acsStylePaste(next.acsStylePaste());
                    workspace.terminalGestures(next.keyboardBuffering(),next.doubleClickEnter());
                    if (!next.updates().equals(workspace.updateSettings())) workspace.updateSettings(next.updates());
                } finally { workspace.endSettings(); }
                saved=next; baseline=currentShared(); unsaved=true; generation++;
            }
            applying=false;
            if (unsaved) writes.playFromStart();
            refresh();
            return true;
        } catch (IllegalArgumentException e) {
            applying=false; validation=e.getMessage(); refresh(); return false;
        }
    }

    private void persist() {
        writes.stop();
        if (saving || !unsaved || ended) return;
        long written=generation; saving=true; refresh();
        workspace.persistSettings(() -> {
            saving=false; saveFailure=""; unsaved=written!=generation;
            refresh(); workspace.tutorialAction("settings-applied");
            if (unsaved) writes.playFromStart();
            else if (closeRequested) closeSettings();
        },message -> {
            saving=false; closeRequested=false; saveFailure=message; refresh();
            if (written!=generation) writes.playFromStart();
        });
    }

    private boolean requestClose() {
        profiles.commitLogin();
        if (saving || profiles.saving()) { closeRequested=true; return false; }
        if (!saveFailure.isEmpty() || profiles.failedSave()) {
            closeRequested=false;
            return Ui.confirm(dialog,"Settings could not be saved. Close without saving?\n"
                    +"Applied changes remain in memory, but unsaved edits may be lost when Fish exits.\n"
                    +"Cancel to keep your edits open and retry after fixing the error.","Settings not saved");
        }
        apply();
        if (saving || unsaved) { closeRequested=true; persist(); return false; }
        closeRequested=false;
        if ((conflict || !validation.isEmpty() || profiles.dirty()) && !Ui.confirm(dialog,
                "Some edits could not be saved.\nClose and discard only those edits? Already saved changes stay applied.","Unsaved edits")) return false;
        return true;
    }

    public void reload() {
        edits.stop(); editPending=false; loading=true;
        try {
            Appearance a=workspace.appearanceSettings();
            cursorStyle.setValue(a.cursorStyle());
            faintCursor.setSelected(a.faintCursor());
            startup.setSelected(workspace.connectOnStartup()); window.setSelected(a.windowOutline()); pane.setSelected(a.outline());
            loadStartupChoices(workspace.startupLayout());
            skipQueueNotice.setSelected(workspace.skipQueueNotice());
            autoResetTypingErrors.setSelected(workspace.autoResetTypingErrors());
            clickableFunctionKeys.setSelected(workspace.clickableFunctionKeys());
            acsStylePaste.setSelected(workspace.acsStylePaste());
            keyboardBuffering.setSelected(workspace.keyboardBuffering());
            doubleClickEnter.setSelected(workspace.doubleClickEnter());
            tint.setSelected(workspace.highlightActive()); reducedMotion.setSelected(a.reducedMotion()); checkUpdates.setSelected(workspace.updateSettings().startup());
            startupPatches.setSelected(workspace.updateSettings().startupPatches());
            updateChannel.setValue(workspace.updateSettings().channel());
            loadThemes(); flatThemes.clear(); flatThemes.addAll(a.flatThemes()); syncGradientCheck();
            family.setValue(a.font().family()); fontPath.setText(a.font().file());
            Ui.markInvalid(fontPath,false);
            Appearance.PaneInfo i=a.info();
            boolean[] flags={i.header(),i.profile(),i.connection(),i.host(),i.device(),i.footer(),i.status(),i.dimensions(),i.cursor(),i.insert(),i.footerDevice()};
            for (int n=0;n<flags.length;n++) info.get(n).setSelected(flags[n]);
            keyboard.reload(workspace.shortcutOverrides());
            loadPalette(a.terminalPalette()); paletteEnabled();
            saved=draft(); baseline=currentShared(); conflict=false; validation="";
        } finally { loading=false; }
        refresh();
    }

    public void sharedChanged() {
        shortcuts.refresh();
        if (saved==null || applying || syncing || ended) return;
        loadStartupChoices(selectedStartupLayout());
        if (!Objects.equals(baseline,currentShared())) {
            boolean pending;
            try { pending=conflict || !draft().equals(saved); }
            catch (IllegalArgumentException e) { pending=true; }
            if (!pending) reload();
            else { conflict=true; edits.stop(); editPending=false; refresh(); }
        }
    }
}
