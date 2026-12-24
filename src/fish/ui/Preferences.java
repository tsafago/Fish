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
    /** Every page shares one content column, so headings, rows and lists end on the same edge. */
    static final double CONTENT_WIDTH=788;
    private final Workspace workspace;
    private final ListView<String> navigation=new ListView<>(FXCollections.observableArrayList(CATEGORIES));
    private final StackPane pages=new StackPane();
    private final Map<String,Node> pageMap=new LinkedHashMap<>();
    private final Map<String,TopicPage> topicPages=new HashMap<>();
    /** Where Settings has been, as a browser keeps it: going somewhere new drops whatever lay forward of here. */
    private record Place(String category,String topic) {}
    private final List<Place> history=new ArrayList<>();
    private int place=-1;
    private boolean traversing;
    private final ComboBox<UpdateSettings.Channel> updateChannel=new ComboBox<>(
            FXCollections.observableArrayList(UpdateSettings.Channel.values()));
    private final CheckBox startup,window,pane,tint,reducedMotion,checkUpdates,startupPatches;
    // The on/off choices of StateStore.Options, in its order.
    private final CheckBox skipQueueNotice=option("Skip the message queue in-use notice","prefs-skip-queue-notice",
            "Experimental: presses Enter once for this notice. Other program messages stay on screen.");
    private final CheckBox autoResetTypingErrors=option("Automatically reset local input errors","prefs-auto-reset-typing-errors",
            "Recovers from local input errors, including Backspace at a field boundary. A failed paste stops at its first rejected character. Host errors aren't reset.");
    private final CheckBox clickableFunctionKeys=option("Clickable function-key labels (experimental)","prefs-clickable-function-keys",
            "Click an outlined F1-F24 label in the active terminal to send that host key. Drag to select text instead.");
    private final CheckBox acsStylePaste=option("Use ACS-style paste","prefs-acs-style-paste",
            "Overlay clipboard rows onto visible input fields. Text can skip protected cells on the same row.");
    private final CheckBox keyboardBuffering=option("Keyboard buffering","prefs-keyboard-buffering",
            "Keep typing while the host is busy. Clipboard pastes are not buffered.");
    private final CheckBox doubleClickEnter=option("Double-click to send Enter","prefs-double-click-enter",
            "Move the cursor and send Enter when the host is ready. Function-key buttons keep their own action.");
    private final CheckBox clickableLinks=option("Open web links with a click","prefs-clickable-links",
            "Underlines http, https and www addresses under the pointer. Click one to open it in your default browser; drag to select text instead.");
    private final CheckBox repairWarnings=option("Tell me when settings had to be repaired","prefs-repair-warnings",
            "If the settings file has missing or unreadable entries, Fish uses their defaults and keeps a copy of the original. This notice says what was changed.");
    /** The header switch and its details, then from INFO_FOOTER the footer switch and its details in the order the
     *  footer shows them; see infoFlags. */
    private final List<CheckBox> info=new ArrayList<>();
    private static final int INFO_FOOTER=3;
    private static boolean[] infoFlags(Appearance.PaneInfo i) {
        return new boolean[]{i.header(),i.profile(),i.host(),i.footer(),i.status(),i.dimensions(),i.cursor(),i.device(),i.insert()};
    }
    private final ComboBox<Object> theme=new ComboBox<>();
    private final CheckBox gradients=new CheckBox("Use gradient backgrounds");
    private final Set<AppTheme> flatThemes=EnumSet.noneOf(AppTheme.class);
    private final CheckBox faintCursor=new CheckBox("Keep a faint cursor while it blinks");
    private final ComboBox<String> palette=new ComboBox<>();
    private final PrimaryColorBar primaryColor=new PrimaryColorBar(this::primaryChanged);
    private final PalettePreview palettePreview=new PalettePreview(false);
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
    private final Label fontStatus=SettingRows.note(""),paletteStatus=SettingRows.note("");
    private final Button retryButton,reloadButton;
    private final Stage dialog;
    private Draft saved;
    private Shared baseline;
    /** The update folder in this window's draft, empty for GitHub. It has no control here: see {@link UpdateSourceDialog}. */
    private String updateFolder;
    private UpdateSourceDialog sourceDialog;

    private record StartupChoice(UUID id,String label) {
        @Override public String toString() { return label; }
    }
    private static CheckBox option(String text,String id,String help) {
        CheckBox box=new CheckBox(text);
        box.setId(id);
        box.setAccessibleHelp(help);
        box.setTooltip(new Tooltip(help));
        return box;
    }
    private StateStore.Options options() {
        return new StateStore.Options(skipQueueNotice.isSelected(),autoResetTypingErrors.isSelected(),clickableFunctionKeys.isSelected(),
                acsStylePaste.isSelected(),keyboardBuffering.isSelected(),doubleClickEnter.isSelected(),clickableLinks.isSelected(),repairWarnings.isSelected());
    }
    private void showOptions(StateStore.Options value) {
        skipQueueNotice.setSelected(value.skipQueueNotice());
        autoResetTypingErrors.setSelected(value.autoResetTypingErrors());
        clickableFunctionKeys.setSelected(value.clickableFunctionKeys());
        acsStylePaste.setSelected(value.acsStylePaste());
        keyboardBuffering.setSelected(value.keyboardBuffering());
        doubleClickEnter.setSelected(value.doubleClickEnter());
        clickableLinks.setSelected(value.clickableLinks());
        repairWarnings.setSelected(value.repairWarnings());
    }
    private record Shared(Appearance appearance,AppTheme theme,boolean tint,boolean startup,UUID startupLayout,StateStore.Options options,UpdateSettings updates,Map<String,String> keys) {}
    private Shared currentShared() {
        return new Shared(workspace.appearanceSettings(),Ui.selectedTheme(),workspace.highlightActive(),workspace.connectOnStartup(),
                workspace.startupLayout(),workspace.options(),workspace.updateSettings(),workspace.shortcutOverrides());
    }
    private record Draft(boolean startup,UUID startupLayout,StateStore.Options options,Object theme,Appearance.FontChoice font,boolean window,boolean pane,boolean tint,boolean reducedMotion,Set<AppTheme> flatThemes,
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
        showOptions(workspace.options());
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
        updateFolder=workspace.updateSettings().folder();

        keyboard=new KeyboardEditor(workspace);
        profiles=new ProfilesEditor(workspace,workspace.active()==null ? workspace.lastProfile() : workspace.active().profile());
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
        gradients.setTooltip(new Tooltip("Use subtle gradients on window backgrounds and menus in built-in app themes. Fields, buttons and the terminal stay flat."));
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
                if (CUSTOM_COLOR.equals(newV) && defaultCustomColor==null)
                    defaultCustomColor=Profile.formatCustomColor(HostPalette.primaryPreviewRgb(
                            oldV==null ? workspace.appearanceSettings().terminalPalette() : oldV));
                syncPrimaryColor();
                edited(false);
                refreshColorControls();
                workspace.tutorialAction("appearance-palette");
            }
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
        String[] names={"Show pane header","Profile name","Host address",
                "Show pane footer","Connection and input status","Screen rows and columns","Cursor row and column","Device name","Insert mode"};
        boolean[] flags=infoFlags(i);
        for (int n=0;n<names.length;n++) {
            CheckBox cb=new CheckBox(names[n]);
            cb.setSelected(flags[n]);
            info.add(cb);
        }
        info.get(0).selectedProperty().addListener((o,oldV,newV) -> { if (!loading) workspace.tutorialAction("appearance-header"); });
        info.get(INFO_FOOTER).selectedProperty().addListener((o,oldV,newV) -> { if (!loading) workspace.tutorialAction("appearance-footer"); });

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
        addPage("Keyboard Shortcuts",keyboard,false);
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
            attach(activePage);
            if (oldV!=null && activePage!=null) Ui.animateSubtle(activePage,0.65,0.0,75);
            if (newV.equals("Updates")) workspace.updateController().ensureCheck();
            visited();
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
        // The side buttons of a mouse step through the pages and topics visited, wherever the pointer is.
        dialog.getScene().addEventFilter(javafx.scene.input.MouseEvent.ANY,e -> {
            int step=e.getButton()==javafx.scene.input.MouseButton.BACK ? -1
                    : e.getButton()==javafx.scene.input.MouseButton.FORWARD ? 1 : 0;
            if (step==0) return;
            if (e.getEventType()==javafx.scene.input.MouseEvent.MOUSE_PRESSED) travel(step);
            e.consume();
        });
        dialog.setOnShown(e -> { navigation.requestFocus(); workspace.tutorialChanged(); attachRest(250); });

        saved=draft();
        baseline=currentShared();

        startup.selectedProperty().addListener((o,oldV,newV) -> {
            if (!loading) { edited(false); workspace.tutorialAction("startup-changed"); }
        });
        for (CheckBox cb:List.of(skipQueueNotice,autoResetTypingErrors,clickableFunctionKeys,acsStylePaste,keyboardBuffering,doubleClickEnter,clickableLinks,repairWarnings,window,pane,tint,reducedMotion,checkUpdates,startupPatches)) {
            cb.selectedProperty().addListener((o,oldV,newV) -> edited(false));
        }
        for (int idx=0;idx<info.size();idx++) {
            CheckBox cb=info.get(idx);
            cb.selectedProperty().addListener((o,oldV,newV) -> edited(false));
        }
        fontPath.textProperty().addListener((o,oldV,newV) -> edited(true));
        keyboard.setOnDraftChanged(() -> edited(false));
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
    public ComboBox<Appearance.CursorStyle> cursorStyleCombo() { return cursorStyle; }
    public ComboBox<String> familyCombo() { return family; }
    public CheckBox reducedMotionCheck() { return reducedMotion; }
    public CheckBox gradientCheck() { return gradients; }
    static String categoryLabel(String category) { return "Shortcuts".equals(category) ? "Desktop Shortcuts" : category; }
    public Label errorLabel() { return error; }
    public Button reloadButton() { return reloadButton; }
    public Button retryButton() { return retryButton; }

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

    private void visited() {
        String category=category();
        if (traversing || category==null) return;
        TopicPage page=topicPages.get(category);
        Place now=new Place(category,page==null ? null : page.active);
        if (place>=0 && now.equals(history.get(place))) return;
        history.subList(place+1,history.size()).clear();
        history.add(now);
        place=history.size()-1;
    }

    /** Steps back (-1) or forward (1) through the places visited; false at either end. */
    boolean travel(int step) {
        int next=place+step;
        if (next<0 || next>=history.size()) return false;
        Place target=history.get(next);
        traversing=true;
        try {
            navigation.getSelectionModel().select(target.category());
            TopicPage page=topicPages.get(target.category());
            if (page!=null) {
                if (target.topic()==null) page.showOverview(false); else page.showTopic(target.topic());
            }
        } finally { traversing=false; }
        place=next;
        return true;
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
        // Applies on every step of a drag, not only on release; the disk write still waits for it to settle.
        edited(false);
    }

    private void refreshInkPreview() {
        boolean overridden=theme.getValue() instanceof ColorTheme;
        palettePreview.show(effectivePaletteValue(),overridden);
        profiles.defaultPalette(effectivePaletteValue(),overridden);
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
        primaryColor.setAvailable(!isCustom);
        profiles.setPaletteAvailability(isCustom);
        paletteStatus.setText(isCustom ? "This custom app theme supplies terminal colors. Choose a built-in app theme to use terminal palettes." : "");
        paletteStatus.setVisible(isCustom);
        paletteStatus.setManaged(isCustom);
    }

    private void syncGradientCheck() {
        boolean builtin=theme.getValue() instanceof AppTheme;
        gradients.setDisable(!builtin);
        gradients.setSelected(builtin ? !flatThemes.contains(theme.getValue()) : flatThemes.size()!=AppTheme.values().length);
    }

    /* A page joins the window when it is first opened: styling six pages to show one is what made Settings slow to appear. */
    private void attach(Node page) {
        if (page==null || page.getParent()!=null) return;
        pages.getChildren().add(page);
        // Controls build their inner parts when styled; do it now so the page is complete the moment it is opened.
        if (page.getScene()!=null) page.applyCss();
    }
    /* Once the window is on screen the other pages follow one at a time, so moving between them is immediate too. */
    private void attachRest(double delay) {
        javafx.animation.PauseTransition wait=new javafx.animation.PauseTransition(javafx.util.Duration.millis(delay));
        wait.setOnFinished(e -> {
            if (ended) return;
            for (Node page:pageMap.values()) {
                if (page.getParent()==null) { attach(page); attachRest(60); return; }
            }
        });
        wait.play();
    }
    /** Pages that have joined the window so far. */
    int attachedPages() { return pages.getChildren().size(); }
    /** Styles and lays out every page once, to prepare the startup cache. Nothing is selected, checked or saved. */
    public void warm() {
        javafx.scene.Parent root=dialog.getScene().getRoot();
        for (Node page:pageMap.values()) {
            attach(page);
            for (Node other:pageMap.values()) { other.setVisible(other==page); other.setManaged(other==page); }
            root.applyCss();
            root.layout();
        }
        String current=category();
        pageMap.forEach((k,node) -> { boolean match=k.equals(current); node.setVisible(match); node.setManaged(match); });
    }

    private void addPage(String name,Region body,boolean scroll) {
        BorderPane page=new BorderPane();
        Label heading=new Label(categoryLabel(name));
        heading.getStyleClass().add("fish-page-heading");
        heading.setMaxWidth(Double.MAX_VALUE);
        page.setTop(heading);
        body.getStyleClass().add("fish-settings-body");
        body.setMaxWidth(CONTENT_WIDTH);
        if (scroll) {
            page.setCenter(scroller(body));
        } else {
            page.setCenter(body);
            BorderPane.setAlignment(body,Pos.TOP_LEFT);
        }
        pageMap.put(name,page);
    }

    private record Topic(String title,String summary,Region body,boolean scroll) {
        Topic(String title,String summary,Region body) { this(title,summary,body,true); }
    }

    private void addTopics(String category,List<Topic> topics) {
        TopicPage page=new TopicPage(category,topics);
        topicPages.put(category,page);
        pageMap.put(category,page);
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
            overview.setMaxWidth(CONTENT_WIDTH);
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
                Label label=new Label(topic.title());
                label.getStyleClass().addAll("fish-section-title","fish-topic-title");
                Label summary=SettingRows.note(topic.summary());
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
                topic.body().setMaxWidth(CONTENT_WIDTH);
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
            if (topicPages.get(category())==this) visited();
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

    private static void setShown(Node node,boolean shown) { SettingRows.shown(node,shown); }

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

    private static FileChooser settingsChooser(String title) {
        FileChooser chooser=new FileChooser();
        chooser.setTitle(title);
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Fish settings (*.xml)","*.xml"));
        return chooser;
    }

    private void exportSettings() {
        FileChooser chooser=settingsChooser("Export Fish settings");
        chooser.setInitialFileName("Fish-settings-"+java.time.LocalDate.now()+".xml");
        java.io.File chosen=chooser.showSaveDialog(dialog);
        if (chosen==null) return;
        workspace.exportSettings(chosen.toPath(),() -> { if (dialog.isShowing()) Ui.message(dialog,"Settings were saved to "+chosen+".\n\n"
                +"Saved passwords stay in Windows Credential Manager and are not in the file.","Export settings"); },
                message -> Ui.error(dialog,"Settings were not exported: "+message));
    }

    private void importSettings() {
        java.io.File chosen=settingsChooser("Import Fish settings").showOpenDialog(dialog);
        if (chosen==null) return;
        fish.model.StateStore.State imported;
        try { imported=workspace.readSettings(chosen.toPath()); }
        catch (java.io.IOException | IllegalArgumentException e) {
            Ui.error(dialog,"This file can't be imported, and nothing was changed.\n\n"+e.getMessage());
            return;
        }
        int count=imported.profiles().size();
        if (!Ui.confirm(dialog,"Replace this workspace's profiles, shortcuts and settings with the "+count+(count==1 ? " profile" : " profiles")
                +" and settings in "+chosen.getName()+"?\n\nAll sessions close and Fish closes; open it again to use them. "
                +"Your present settings are kept as a workspace-before-import file in Fish's data folder. Saved Windows passwords are not changed.",
                "Import settings")) return;
        workspace.replaceSettings(imported,message -> Ui.error(dialog,"Settings were not imported: "+message));
    }

    private List<Topic> appearanceTopics() {
        VBox windowLook=new VBox(), colors=new VBox(), font=new VBox(), panesLook=new VBox();
        for (ComboBox<?> cb:List.of(theme,palette,cursorStyle,family)) cb.setMaxWidth(Double.MAX_VALUE);

        windowLook.getChildren().addAll(SettingRows.row("App theme",theme),SettingRows.toggle(gradients));
        palette.setTooltip(new Tooltip("Applies to profiles set to Use default. Profile overrides stay the same."));
        HBox colorInput=SettingRows.row("Custom color",primaryColor,primaryColor.hue);
        colorInput.setId("prefs-primary-color-editor");
        colors.getChildren().addAll(SettingRows.row("Default terminal color",palette),colorInput,
                SettingRows.row("Terminal preview",palettePreview,palettePreview),paletteStatus);
        cursorStyle.setTooltip(new Tooltip("Replace mode uses an underline or outline; Insert fills the cell. Filled uses a block in both modes."));

        targets.put("theme",theme); targets.put("palette",palette); targets.put("primary-color",primaryColor.hue);

        font.getChildren().addAll(SettingRows.row("Fixed-width font",family),SettingRows.row("Cursor style",cursorStyle),SettingRows.toggle(faintCursor));
        targets.put("font",family);

        fontPath.setAccessibleText("Local custom TTF or OTF font path");
        fontPath.setPromptText("Optional .ttf or .otf path");
        fontPath.setMinWidth(0);
        HBox.setHgrow(fontPath,Priority.ALWAYS);
        Button browse=Ui.button("Browse...",() -> {
            FileChooser chooser=new FileChooser();
            chooser.setTitle("Choose terminal font");
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Local monospaced fonts (*.ttf, *.otf)","*.ttf","*.otf"));
            File chosen=chooser.showOpenDialog(dialog);
            if (chosen!=null) fontPath.setText(chosen.getAbsolutePath());
        });
        browse.setMinWidth(Region.USE_PREF_SIZE);
        HBox fontFile=new HBox(8,fontPath,browse);
        fontFile.setAlignment(Pos.CENTER_LEFT);
        font.getChildren().add(SettingRows.row("Custom font file",fontFile,fontPath));

        Label preview=new Label("Aa 0O 1Il | {} @#");
        preview.setStyle("-fx-font-family: 'Consolas'; -fx-font-size: 15px;");
        preview.getStyleClass().add("fish-setting-sample");
        preview.setAccessibleText("Font sample");
        Button checkFont=Ui.button("Check font",() -> {
            try {
                Font resolved=TerminalFonts.resolve(fontChoice());
                TerminalFonts.validate(resolved,workspace.profileList());
                preview.setStyle("-fx-font-family: '"+resolved.getFamily()+"'; -fx-font-size: 15px;");
                fontStatus.setText(""); SettingRows.shown(fontStatus,false);
                Ui.markInvalid(fontPath,false);
            } catch (IOException | IllegalArgumentException e) {
                fontStatus.setText(e.getMessage());
                fontStatus.setTooltip(new Tooltip(e.getMessage()));
                SettingRows.shown(fontStatus,true);
                Ui.markInvalid(fontPath,true);
            }
        });
        preview.setMinWidth(0);
        preview.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(preview,Priority.ALWAYS);
        checkFont.setMinWidth(Region.USE_PREF_SIZE);
        HBox sample=new HBox(8,preview,checkFont);
        sample.setAlignment(Pos.CENTER_LEFT);
        font.getChildren().add(SettingRows.row("Font preview",sample,checkFont));
        Ui.role(fontStatus,"error");
        SettingRows.shown(fontStatus,false);
        font.getChildren().add(fontStatus);

        for (int group=0;group<2;group++) {
            int start=group==0 ? 0 : INFO_FOOTER,end=group==0 ? INFO_FOOTER : info.size();
            CheckBox visibility=info.get(start);
            Node[] details=new Node[end-start-1];
            for (int n=start+1;n<end;n++) {
                details[n-start-1]=SettingRows.toggle(info.get(n));
                info.get(n).disableProperty().bind(visibility.selectedProperty().not());
            }
            panesLook.getChildren().addAll(SettingRows.toggle(visibility),SettingRows.dependents(visibility,details));
        }
        targets.put("header",info.get(0)); targets.put("footer",info.get(INFO_FOOTER));
        panesLook.getChildren().addAll(SettingRows.toggle(window),SettingRows.toggle(pane),SettingRows.toggle(tint),SettingRows.toggle(reducedMotion));
        targets.put("outline",window);
        return List.of(new Topic("Window appearance","Choose the window theme and whether it uses gradients.",windowLook),
                new Topic("Terminal colors","Set the terminal colors inherited by profiles.",colors),
                new Topic("Font and cursor","Choose a font and how the terminal cursor behaves.",font),
                new Topic("Panes and motion","Decide which pane details and motion effects are visible.",panesLook));
    }

    private List<Topic> generalTopics() {
        VBox start=new VBox(), input=new VBox(), maintenance=new VBox();
        startupChoice.setMaxWidth(Double.MAX_VALUE);
        start.getChildren().addAll(SettingRows.row("Default Fish shortcut",startupChoice),SettingRows.toggle(startup),SettingRows.toggle(skipQueueNotice),
                SettingRows.toggle(repairWarnings));
        targets.put("startup-layout",startupChoice);
        targets.put("startup",startup);

        input.getChildren().addAll(SettingRows.toggle(keyboardBuffering),SettingRows.toggle(doubleClickEnter),
                SettingRows.toggle(autoResetTypingErrors),SettingRows.toggle(clickableFunctionKeys),
                SettingRows.toggle(clickableLinks),SettingRows.toggle(acsStylePaste));

        Optional<Path> appImage=UserInstaller.currentAppImage();
        Path targetInstallDir=UserInstaller.defaultInstallDirectory();
        boolean alreadyInstalled=appImage.isPresent() && UserInstaller.isInstalledLocation(appImage.get());
        boolean alreadySystemInstalled=appImage.isPresent() && UserInstaller.isSystemInstalledLocation(appImage.get());
        Label installStatus=SettingRows.note(appImage.isEmpty()
                ? "Development build"
                : alreadySystemInstalled
                ? "Installed for all users"
                : alreadyInstalled
                ? "Installed for this account"
                : "Portable copy");
        CheckBox desktopLink=new CheckBox("Add a Desktop shortcut when installing");
        Label installFeedback=SettingRows.note("");
        SettingRows.shown(installFeedback,false);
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
            SettingRows.shown(installFeedback,true);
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
        HBox desktopRow=SettingRows.toggle(desktopLink);
        SettingRows.shown(desktopRow,!installBtn.isDisable());
        maintenance.getChildren().addAll(SettingRows.described(SettingRows.action("Install Fish",installBtn),installStatus),
                desktopRow,installFeedback);

        Label kioskNote=SettingRows.note("Only desktop shortcuts can open Fish. Panes and settings are locked.");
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
        HBox kioskActions=new HBox(8,personal,kioskToggle);
        kioskActions.setAlignment(Pos.CENTER_RIGHT);
        Button exportSettings=Ui.button("Export...",this::exportSettings), importSettings=Ui.button("Import...",this::importSettings);
        exportSettings.setId("prefs-export-settings"); importSettings.setId("prefs-import-settings");
        HBox transfer=new HBox(8,exportSettings,importSettings);
        transfer.setAlignment(Pos.CENTER_RIGHT);
        maintenance.getChildren().addAll(SettingRows.described(SettingRows.action("Kiosk mode",kioskActions),kioskNote),
                SettingRows.described(SettingRows.action("Settings file",transfer),
                        SettingRows.note("Profiles, shortcuts and settings in one file, as a backup or for another computer. Passwords are never included.")),
                SettingRows.action("Reset this workspace",Ui.button("Factory reset...",workspace::factoryDefaults)));
        return List.of(new Topic("When Fish opens","Choose a layout and how Fish restores its sessions.",start),
                new Topic("Terminal input","Control typing, paste, and clickable function keys and web links.",input),
                new Topic("Workspace maintenance","Install Fish, set kiosk mode, move settings, or reset the workspace.",maintenance));
    }

    private List<Topic> updateTopics() {
        updateChannel.setMaxWidth(Double.MAX_VALUE);
        VBox channel=SettingRows.described(SettingRows.row("Update channel",updateChannel),
                SettingRows.note("Manual checks always include patches in your selected channel."));
        BorderPane releases=new BorderPane();
        releases.setTop(channel);
        releases.setCenter(workspace.updateController().panel(dialog,() -> dirty() || saving() || profiles.dirty(),
                updateChannel::getValue,() -> updateFolder,this::chooseUpdateSource));
        updateChannel.valueProperty().addListener((o,old,value) -> {
            if (!loading) workspace.updateController().refreshAvailability();
        });
        VBox startupChecks=new VBox(SettingRows.toggle(checkUpdates),SettingRows.toggle(startupPatches));
        return List.of(new Topic("Release channel","Choose eligible releases, check manually, and read release notes.",releases,false),
                new Topic("Startup checks","Choose when Fish looks for new releases and patches.",startupChecks));
    }

    private UpdateSettings updateChoices() {
        UpdateSettings policy=workspace.updateSettings();
        return new UpdateSettings(checkUpdates.isSelected(),updateChannel.getValue(),policy.ignoredVersion(),startupPatches.isSelected(),updateFolder);
    }

    /** What holding Check for updates down opens. The choice is saved like any other setting. */
    private void chooseUpdateSource() {
        if (ended || KioskMode.isEnabled()) return;
        if (sourceDialog!=null && sourceDialog.stage.isShowing()) { sourceDialog.stage.toFront(); return; }
        sourceDialog=new UpdateSourceDialog(dialog,workspace.updateController().service(),updateFolder,place -> {
            if (ended || place.equals(updateFolder)) return;
            updateFolder=place;
            edited(false);
            workspace.updateController().refreshAvailability();
        });
        if (workspace.isShowing()) sourceDialog.stage.show();
    }
    UpdateSourceDialog updateSourceDialog() { return sourceDialog; }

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

    private Draft draft() { return draft(fontChoice(),keyboard.draft()); }

    private Draft draft(Appearance.FontChoice font,Map<String,String> keys) {
        return new Draft(startup.isSelected(),selectedStartupLayout(),options(),theme.getValue(),font,window.isSelected(),pane.isSelected(),tint.isSelected(),reducedMotion.isSelected(),Set.copyOf(flatThemes),
                new Appearance.PaneInfo(info.get(0).isSelected(),info.get(INFO_FOOTER).isSelected(),info.get(1).isSelected(),info.get(2).isSelected(),
                        info.get(4).isSelected(),info.get(7).isSelected(),info.get(5).isSelected(),info.get(6).isSelected(),info.get(8).isSelected()),
                cursorStyle.getValue(),effectivePaletteValue(),faintCursor.isSelected(),
                updateChoices(),keys);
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
            Draft next=draft(font,keys);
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
                    workspace.options(next.options());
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
            showOptions(workspace.options());
            tint.setSelected(workspace.highlightActive()); reducedMotion.setSelected(a.reducedMotion()); checkUpdates.setSelected(workspace.updateSettings().startup());
            startupPatches.setSelected(workspace.updateSettings().startupPatches());
            updateChannel.setValue(workspace.updateSettings().channel());
            updateFolder=workspace.updateSettings().folder();
            loadThemes(); flatThemes.clear(); flatThemes.addAll(a.flatThemes()); syncGradientCheck();
            family.setValue(a.font().family()); fontPath.setText(a.font().file());
            Ui.markInvalid(fontPath,false);
            Appearance.PaneInfo i=a.info();
            boolean[] flags=infoFlags(i);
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
