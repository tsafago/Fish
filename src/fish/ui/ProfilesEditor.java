package fish.ui;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import javafx.beans.binding.Bindings;
import javafx.beans.value.ChangeListener;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.css.PseudoClass;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.*;
import fish.model.ColorRole;
import fish.model.Profile;

/** Settings > Profiles: the saved profiles on the left, the selected profile's rows on the right. Edits save as you make them. */
public final class ProfilesEditor extends BorderPane {
    private final ComboBox<String> terminalColors=new ComboBox<>(Preferences.paletteOptions(true));
    private final ComboBox<String> terminalEffect=new ComboBox<>(FXCollections.observableArrayList(Profile.EFFECTS));
    private final PrimaryColorBar terminalHue=new PrimaryColorBar(this::terminalColorChanged);
    private final PalettePreview terminalPreview=new PalettePreview(true);
    private String customTerminalColor;
    private String defaultPalette;
    private boolean paletteOverridden;
    private final Workspace workspace;
    private final ObservableList<Profile> items=FXCollections.observableArrayList();
    /** The right margin of a Settings page ({@code .fish-settings-body}). */
    private static final double PAGE_MARGIN=24;
    private final ListView<Profile> list=new ListView<>(items);
    private final TextField name=new TextField(),host=new TextField();
    private final TextField device=new TextField(),username=new TextField();
    private final PasswordField password=new PasswordField();
    private final HBox passwordWrapper;
    private final ComboBox<Profile.Authentication> authentication=new ComboBox<>(FXCollections.observableArrayList(Profile.Authentication.values()));
    private final CheckBox automatic=new CheckBox("Sign in automatically");
    private final CheckBox remember=new CheckBox("Save password");
    private final ComboBox<Object> loginFrom=new ComboBox<>();
    private final VBox form=new VBox();
    private final HBox loginRow,usernameRow,passwordRow,automaticRow,rememberRow;
    private final Label error=new Label(" ");
    private final Button retry,discard,add;
    private static final PseudoClass DROP_ABOVE=PseudoClass.getPseudoClass("drop-above"),DROP_BELOW=PseudoClass.getPseudoClass("drop-below");
    private Profile dragged;
    /** Profiles whose terminal color was chosen by hand while this page was open; renaming one never changes its color. */
    private final Set<UUID> handPicked=new HashSet<>();
    private Profile selected,credentialOrigin;
    private boolean loading,dirty,loginChanges,saving,credentialSaving,credentialFailure,passwordModeInitialized;
    private long generation;
    private boolean diskUnsaved;
    private String saveFailure="",draftError="";
    private Runnable onDraftChanged=() -> {};

    public ProfilesEditor(Workspace workspace,Profile initial) {
        this.workspace=workspace;
        items.setAll(workspace.profileList());
        getStyleClass().add("fish-profiles");

        list.getSelectionModel().setSelectionMode(SelectionMode.SINGLE);
        list.setAccessibleText("Saved workstation profiles");
        list.getStyleClass().add("fish-profile-list");
        list.setFixedCellSize(36);
        list.setMinHeight(96);
        list.setCellFactory(ignored -> new ListCell<>() {
            private final Label label=new Label();
            private final Button remove=Ui.iconButton("Delete profile","trash",ColorRole.MUTED,() -> { if (getItem()!=null) delete(getItem()); });
            private final HBox row=new HBox(6,label,remove);
            {
                row.setAlignment(Pos.CENTER_LEFT);
                label.setMinWidth(0);
                label.setMaxWidth(Double.MAX_VALUE);
                HBox.setHgrow(label,Priority.ALWAYS);
                label.getStyleClass().add("fish-setting-label");
                remove.getStyleClass().add("fish-profile-delete");
                // Shown for the row under the pointer, and for the keyboard-focused row.
                remove.visibleProperty().bind(Bindings.createBooleanBinding(() ->
                        !isEmpty() && dragged==null && (isHover() || remove.isFocused()
                        || (list.isFocused() && getIndex()==list.getFocusModel().getFocusedIndex())),
                        emptyProperty(),hoverProperty(),remove.focusedProperty(),list.focusedProperty(),
                        indexProperty(),list.getFocusModel().focusedIndexProperty()));
                setOnDragDetected(e -> {
                    if (isEmpty() || getItem()==null || credentialSaving || items.size()<2) return;
                    dragged=getItem();
                    startFullDrag();
                    e.consume();
                });
                setOnMouseDragOver(e -> dropCue(this,e.getY()));
                setOnMouseDragExited(e -> dropCue(this,-1));
                setOnMouseDragReleased(e -> {
                    Profile moving=dragged;
                    boolean below=isEmpty() || e.getY()>getHeight()/2;
                    int target=isEmpty() ? items.size()-1 : getIndex();
                    dropCue(this,-1);
                    dragged=null;
                    if (moving!=null) moveTo(moving,target,below);
                    e.consume();
                });
            }
            @Override protected void updateItem(Profile value,boolean empty) {
                super.updateItem(value,empty);
                setGraphic(empty || value==null ? null : row);
                if (!empty && value!=null) {
                    label.setText(value.name());
                    remove.setAccessibleText("Delete "+value.name());
                    setAccessibleText(value.name());
                }
            }
        });
        list.addEventFilter(javafx.scene.input.MouseEvent.MOUSE_RELEASED,e -> Ui.runLater(() -> dragged=null));
        list.setTooltip(new Tooltip("Drag a profile to reorder it."));
        list.addEventFilter(KeyEvent.KEY_PRESSED,e -> {
            if (e.isControlDown() && e.getCode()==KeyCode.UP) { move(-1); e.consume(); }
            else if (e.isControlDown() && e.getCode()==KeyCode.DOWN) { move(1); e.consume(); }
            else if (e.getCode()==KeyCode.DELETE) { delete(); e.consume(); }
        });

        add=Ui.button("New profile",() -> addProfile(false));
        add.setMaxWidth(Double.MAX_VALUE);
        VBox sidebar=new VBox(8,list,add);
        sidebar.getStyleClass().add("fish-profile-picker");
        sidebar.setMinWidth(210);
        sidebar.setPrefWidth(236);
        sidebar.setMaxWidth(236);
        VBox.setVgrow(list,Priority.ALWAYS);

        for (ComboBox<?> choice:List.of(authentication,loginFrom,terminalColors,terminalEffect)) choice.setMaxWidth(Double.MAX_VALUE);
        device.setPromptText("Assigned by IBM i");
        device.setTooltip(new Tooltip("Optional. Leave blank to let IBM i assign a device name."));
        terminalColors.setCellFactory(cells -> Preferences.newPaletteCell());
        terminalColors.setButtonCell(Preferences.newPaletteCell());
        terminalColors.setTooltip(new Tooltip("Use default follows the Default terminal color in Appearance. Some custom app themes supply their own terminal colors."));
        terminalHue.hue.setAccessibleText("Custom terminal hue");
        setPaletteAvailability(Ui.customTheme());
        password.setTooltip(new Tooltip("Leave blank to keep a saved password. Automatic sign-in supports 1-128 printable ASCII characters."));
        passwordWrapper=Ui.revealablePassword(password);

        loginRow=SettingRows.row("Use login from",loginFrom);
        usernameRow=SettingRows.row("Username",username);
        passwordRow=SettingRows.row("Password",passwordWrapper,password);
        automaticRow=SettingRows.toggle(automatic);
        rememberRow=SettingRows.toggle(remember);
        form.getChildren().addAll(
                SettingRows.section("Connection"),
                SettingRows.row("Profile name",name),
                SettingRows.row("IBM i address",host),
                SettingRows.row("Device name",device),
                SettingRows.nextSection("Sign-in"),
                SettingRows.row("Sign in with",authentication),
                loginRow,usernameRow,passwordRow,automaticRow,rememberRow,
                SettingRows.nextSection("Terminal"),
                SettingRows.row("Terminal color",terminalColors),
                SettingRows.row("Custom color",terminalHue,terminalHue.hue),
                SettingRows.row("Terminal preview",terminalPreview,terminalPreview),
                SettingRows.row("Terminal effect",terminalEffect));
        form.getStyleClass().add("fish-profile-form");

        terminalColors.valueProperty().addListener((o,old,value) -> {
            if (loading || value==null) return;
            handPicked.add(selected.id());
            if (Preferences.CUSTOM_COLOR.equals(value)) {
                if (customTerminalColor==null) customTerminalColor=Profile.formatCustomColor(
                        HostPalette.primaryPreviewRgb(selected.terminalPalette(workspace.appearanceSettings())));
            }
            syncTerminalHue();
            autoSave();
        });
        terminalEffect.valueProperty().addListener((o,old,value) -> { if (value!=null) autoSave(); });

        // The form scrolls in the page's own right margin, as every other page does, and its controls end on
        // the same edge as theirs whether or not the scroll bar is showing.
        StackPane formHolder=new StackPane(form);
        ScrollPane formScroll=new ScrollPane(formHolder);
        formScroll.setFitToWidth(true);
        formScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        javafx.beans.InvalidationListener gutter=o -> formHolder.setPadding(new Insets(0,
                Math.max(0,formScroll.getViewportBounds().getWidth()-(formScroll.getWidth()-PAGE_MARGIN)),0,0));
        formScroll.viewportBoundsProperty().addListener(gutter);
        formScroll.widthProperty().addListener(gutter);

        Ui.role(error,"error");
        error.setWrapText(true);
        error.setMinWidth(0);
        error.setMaxWidth(Double.MAX_VALUE);
        error.setAccessibleText("Profile save status");
        HBox.setHgrow(error,Priority.ALWAYS);
        retry=Ui.button("Retry",() -> {
            if (failedSave()) { saveFailure=""; persist(); }
            else { credentialFailure=false; commitLogin(); }
        });
        discard=Ui.button("Discard edits",() -> { if (discardChanges()) refreshList(currentOrFirst()); });
        for (Button action:List.of(discard,retry)) action.setMinWidth(Region.USE_PREF_SIZE);
        HBox status=new HBox(8,error,discard,retry);
        status.setAlignment(Pos.CENTER_LEFT);
        status.getStyleClass().add("fish-profile-status");

        BorderPane detail=new BorderPane(formScroll);
        detail.setBottom(status);
        setLeft(sidebar);
        setCenter(detail);
        BorderPane.setMargin(sidebar,new Insets(0,20,0,0));
        BorderPane.setMargin(detail,new Insets(0,-PAGE_MARGIN,0,0));

        for (TextField tf:List.of(name,host,device,username)) {
            tf.textProperty().addListener((o,a,b) -> {
                if (!loading) {
                    Ui.markInvalid(tf,false);
                    autoSave();
                    if (tf==device) workspace.tutorialAction("profile-device");
                    if (tf==host) workspace.tutorialAction("profile-address");
                    if (tf==username) workspace.tutorialAction("profile-username");
                }
            });
        }
        password.textProperty().addListener((o,a,b) -> {
            if (!loading) { credentialFailure=false; autoSave(); }
        });
        ChangeListener<Node> focusListener=(o,old,next) -> {
            if (inPasswordEditor(old) && !inPasswordEditor(next)) commitLogin();
        };
        sceneProperty().addListener((o,old,next) -> {
            if (old!=null) old.focusOwnerProperty().removeListener(focusListener);
            if (next!=null) next.focusOwnerProperty().addListener(focusListener);
        });
        passwordWrapper.addEventFilter(KeyEvent.KEY_PRESSED,e -> {
            if (e.getCode()==KeyCode.ENTER && e.getTarget() instanceof TextField) { commitLogin(); e.consume(); }
        });
        automatic.selectedProperty().addListener((o,a,b) -> {
            if (!loading) { autoSave(); workspace.tutorialAction("profile-login-options"); }
        });
        remember.selectedProperty().addListener((o,a,b) -> {
            if (!loading) { autoSave(); if (!b) commitLogin(); workspace.tutorialAction("profile-login-options"); }
        });
        authentication.valueProperty().addListener((obs,oldV,newV) -> {
            if (loading || newV==null) return;
            loading=true;
            if (kerberos()) {
                if (!discardPassword()) { authentication.setValue(oldV); loading=false; return; }
            } else if (!passwordModeInitialized) {
                passwordModeInitialized=true;
                automatic.setSelected(true);
                remember.setSelected(true);
            }
            loading=false;
            updateLoginControls();
            autoSave();
            if (!kerberos()) workspace.tutorialAction("profile-password-mode");
        });
        loginFrom.valueProperty().addListener((obs,oldV,newV) -> {
            if (loading || newV==null) return;
            loading=true;
            if (!discardPassword()) { loginFrom.setValue(oldV); loading=false; return; }
            if (newV instanceof Profile source) {
                username.setText(source.username());
                automatic.setSelected(source.automaticSignOn());
                remember.setSelected(source.rememberPassword());
            } else {
                automatic.setSelected(true);
                remember.setSelected(true);
                passwordModeInitialized=true;
            }
            loading=false;
            updateLoginControls();
            autoSave();
        });
        list.getSelectionModel().selectedItemProperty().addListener((obs,oldV,newV) -> {
            if (loading || newV==null || newV.equals(selected)) return;
            if (commitLogin() || credentialSaving || !discardChanges()) {
                loading=true; list.getSelectionModel().select(selected); loading=false; return;
            }
            load(newV);
        });

        selected=initial;
        list.getSelectionModel().select(initial);
        load(initial);
    }

    /** Shows a saved profile, unless a pending login or unsaved edit keeps the current one open. */
    public void show(Profile profile) {
        Profile current=workspace.profileList().stream().filter(p -> p.id().equals(profile.id())).findFirst().orElse(null);
        if (current==null) return;
        list.getSelectionModel().select(current);
        list.scrollTo(current);
    }

    public void setOnDraftChanged(Runnable listener) { this.onDraftChanged=Objects.requireNonNull(listener); }
    public Button retryButton() { return retry; }
    public Button addButton() { return add; }
    public ListView<Profile> profileListView() { return list; }
    public TextField nameField() { return name; }
    public TextField hostField() { return host; }
    public TextField deviceField() { return device; }
    public PasswordField passwordField() { return password; }
    public ComboBox<String> terminalColorCombo() { return terminalColors; }
    public ComboBox<String> terminalEffectCombo() { return terminalEffect; }
    public Slider terminalColorHue() { return terminalHue.hue; }
    public ComboBox<Profile.Authentication> authenticationCombo() { return authentication; }
    public CheckBox rememberCheck() { return remember; }
    public Label errorLabel() { return error; }

    public boolean dirty() { return dirty || diskUnsaved; }
    public boolean saving() { return saving || credentialSaving; }
    public boolean failedSave() { return !saveFailure.isEmpty(); }
    public String error() { return error.getText(); }
    public void discard() {
        loading=true; password.clear(); loading=false;
    }

    public void rebaseDisplay() {
        if (loading || dirty || credentialSaving) return;
        Profile current=currentOrFirst();
        if (!current.equals(selected) || !items.equals(workspace.profileList())) refreshList(current);
    }

    void setPaletteAvailability(boolean customTheme) {
        boolean locked=credentialSaving || customTheme;
        terminalColors.setDisable(locked);
        terminalHue.setAvailable(!locked);
    }

    /** Appearance's default terminal color, which a profile set to Use default follows. */
    void defaultPalette(String palette,boolean overridden) {
        defaultPalette=palette; paletteOverridden=overridden;
        syncTerminalHue();
    }

    private void terminalColorChanged(String hex) {
        if (loading) return;
        handPicked.add(selected.id());
        customTerminalColor=hex;
        terminalPreview.show(hex,paletteOverridden);
        if (!Preferences.CUSTOM_COLOR.equals(terminalColors.getValue())) {
            loading=true;
            try { terminalColors.setValue(Preferences.CUSTOM_COLOR); }
            finally { loading=false; }
        }
        // Applies on every step of a drag, not only when the pointer is released.
        autoSave();
    }

    private void loadTerminalColor(String value) {
        customTerminalColor=Profile.isCustomColor(value) ? value : null;
        terminalColors.setValue(customTerminalColor!=null ? Preferences.CUSTOM_COLOR : value);
        syncTerminalHue();
    }

    private void syncTerminalHue() {
        String value=terminalColors.getValue();
        if (value==null) return;
        String palette=!Profile.INHERIT_PALETTE.equals(value) ? value
                : defaultPalette!=null ? defaultPalette : workspace.appearanceSettings().terminalPalette();
        String shown=Preferences.CUSTOM_COLOR.equals(value) ? customTerminalColor : palette;
        terminalHue.setColor(Profile.isCustomColor(shown) ? shown : Profile.formatCustomColor(HostPalette.primaryPreviewRgb(shown)));
        terminalPreview.show(shown,paletteOverridden);
    }

    public Node tutorialTarget(String control) {
        return switch (control) {
            case "new" -> add;
            case "authentication" -> authentication;
            case "host" -> host;
            case "username" -> username;
            case "password" -> password;
            case "remember" -> remember;
            case "device" -> device;
            default -> list;
        };
    }

    public boolean kerberos() { return authentication.getValue()==Profile.Authentication.KERBEROS; }

    private void load(Profile profile) {
        selected=profile;
        loading=true;
        loadTerminalColor(profile.theme());
        terminalEffect.setValue(profile.effect());
        name.setText(profile.name()); host.setText(profile.host());
        device.setText(profile.device()); username.setText(profile.username()); password.clear();
        authentication.setValue(profile.authentication());
        List<Object> sources=new ArrayList<>();
        sources.add("Independent login");
        for (Profile source:workspace.profileList()) {
            if (!source.id().equals(profile.id()) && source.loginSource()==null
                    && source.authentication()==Profile.Authentication.PASSWORD && !source.username().isEmpty() && source.rememberPassword())
                sources.add(source);
        }
        loginFrom.setItems(FXCollections.observableArrayList(sources));
        Profile login=workspace.loginProfile(profile);
        loginFrom.setValue(profile.loginSource()!=null ? login : "Independent login");
        username.setText(login.username());
        automatic.setSelected(login.automaticSignOn());
        remember.setSelected(login.rememberPassword());
        passwordModeInitialized=profile.authentication()==Profile.Authentication.PASSWORD;
        credentialOrigin=hasPasswordTarget(profile) ? profile : null;
        credentialFailure=false;
        draftError="";
        for (Node n:List.of(name,host,device,username)) Ui.markInvalid(n,false);
        dirty=false; loginChanges=false; loading=false;
        updateLoginControls();
        refreshStatus();
    }

    private void dropCue(ListCell<Profile> cell,double y) {
        boolean active=dragged!=null && y>=0 && !cell.isEmpty() && cell.getItem()!=dragged;
        cell.pseudoClassStateChanged(DROP_ABOVE,active && y<=cell.getHeight()/2);
        cell.pseudoClassStateChanged(DROP_BELOW,active && y>cell.getHeight()/2);
    }

    /** Drops a dragged profile just above or below the row at {@code target}. */
    void moveTo(Profile moving,int target,boolean below) {
        int from=items.indexOf(moving);
        if (from<0 || target<0 || credentialSaving) return;
        int to=target+(below ? 1 : 0);
        if (to>from) to--;
        to=Math.max(0,Math.min(items.size()-1,to));
        if (to==from) return;
        boolean moved=false;
        loading=true;
        try {
            for (int step=from;step!=to;step+=to>from ? 1 : -1) {
                workspace.moveProfile(moving.id(),to>from ? 1 : -1);
                moved=true;
            }
        } catch (IllegalArgumentException e) {
            error.setText(e.getMessage());
            error.setTooltip(new Tooltip(e.getMessage()));
        } finally {
            items.setAll(workspace.profileList());
            list.getSelectionModel().select(selected);
            loading=false;
        }
        if (moved) changed();
    }

    private UUID loginSource() { return !kerberos() && loginFrom.getValue() instanceof Profile source ? source.id() : null; }

    private void updateLoginControls() {
        boolean independent=loginSource()==null;
        boolean windows=kerberos();
        for (Node input:List.of(username,passwordWrapper,automatic,remember)) {
            input.setDisable(windows || credentialSaving || !independent);
            SettingRows.shown(input,!windows);
        }
        password.setDisable(windows || credentialSaving || !independent);
        for (Node row:List.of(usernameRow,passwordRow,automaticRow,rememberRow)) SettingRows.shown(row,!windows);
        boolean showLogin=!windows && loginFrom.getItems().size()>1;
        SettingRows.shown(loginFrom,showLogin);
        SettingRows.shown(loginRow,showLogin);
    }

    private boolean discardPassword() {
        if (password.getLength()==0) return true;
        if (!Ui.confirm(getScene().getWindow(),"Discard the password you entered?","Unsaved password")) return false;
        password.clear();
        return true;
    }

    private void refreshStatus() {
        boolean failed=failedSave();
        String text=failed ? "Not saved: "+saveFailure : !draftError.isEmpty() ? draftError
                : credentialSaving ? "Saving login..." : loginChanges && password.getLength()==0
                ? "Enter the password to change this saved login, or turn off Save password."
                : loginChanges ? "Password saves when you leave this field." : dirty ? "Profile changes not saved."
                : diskUnsaved ? "Saving..." : generation>0 ? "Saved" : "";
        error.setText(text); Ui.role(error,failed || !draftError.isEmpty() ? "error" : "muted");
        error.setTooltip(text.isEmpty() ? null : new Tooltip(text));
        SettingRows.shown(retry,failed || credentialFailure);
        retry.setDisable(credentialSaving);
        SettingRows.shown(discard,dirty);
        discard.setDisable(credentialSaving);
        onDraftChanged.run();
    }

    private boolean discardChanges() {
        return !dirty || Ui.confirm(getScene()==null ? workspace.stage() : getScene().getWindow(),
                "Discard only unsaved profile edits? Already saved changes stay applied.","Unsaved edits");
    }

    public void addProfile(boolean copy) {
        if (commitLogin() || credentialSaving || !discardChanges()) return;
        Profile profile=copy ? workspace.connectionProfile(selected).duplicate() : Profile.createKerberos("New workstation");
        try {
            loading=true;
            workspace.putProfile(profile);
            refreshList(profile);
            changed();
            name.requestFocus(); name.selectAll();
            workspace.tutorialAction("profile-new");
        } catch (IllegalArgumentException ex) { problem(ex); }
        finally { loading=false; }
    }

    public void refreshList(Profile profile) {
        loading=true; items.setAll(workspace.profileList());
        list.getSelectionModel().select(profile); loading=false; load(profile);
    }

    public void move(int direction) {
        if (credentialSaving) return;
        try {
            workspace.moveProfile(selected.id(),direction);
            loading=true; items.setAll(workspace.profileList());
            list.getSelectionModel().select(selected); loading=false; changed();
            list.scrollTo(selected);
            list.requestFocus();
        } catch (IllegalArgumentException e) {
            error.setText(e.getMessage());
            error.setTooltip(new Tooltip(e.getMessage()));
        }
    }

    public void delete() {
        if (selected!=null) delete(selected);
    }

    private void delete(Profile target) {
        if (credentialSaving) return;
        try {
            workspace.validateDeleteProfile(target.id());
            boolean current=target.id().equals(selected.id());
            // Edits to the profile being deleted go with it. Deleting another one leaves the open form as it is,
            // unless that profile took its sign-in from the one deleted and so changed with it.
            Profile before=current ? null : currentProfile();
            workspace.deleteProfile(target.id());
            handPicked.remove(target.id());
            if (current || !currentProfile().equals(before)) {
                dirty=loginChanges=false;
                refreshList(currentOrFirst());
            } else {
                loading=true;
                try {
                    items.setAll(workspace.profileList());
                    list.getSelectionModel().select(selected);
                    loginFrom.getItems().removeIf(source -> source instanceof Profile p && p.id().equals(target.id()));
                }
                finally { loading=false; }
            }
            changed();
            list.requestFocus();
        } catch (IllegalArgumentException e) {
            error.setText(e.getMessage());
            error.setTooltip(new Tooltip(e.getMessage()));
        }
    }

    private Profile currentProfile() {
        return workspace.profileList().stream().filter(p -> p.id().equals(selected.id())).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("This profile was deleted. Select another profile."));
    }

    private Profile currentOrFirst() {
        List<Profile> profiles=workspace.profileList();
        return profiles.stream().filter(p -> p.id().equals(selected.id())).findFirst().orElse(profiles.getFirst());
    }

    private Profile draft() {
        Profile p=currentProfile();
        if (!p.withDisplay(selected.theme(),selected.effect()).equals(selected))
            throw new IllegalArgumentException("This profile changed elsewhere. Discard edits to reload it.");
        String palette=Preferences.CUSTOM_COLOR.equals(terminalColors.getValue()) ? customTerminalColor : terminalColors.getValue();
        if (Objects.equals(palette,selected.theme())) palette=p.theme();
        else if (!p.theme().equals(selected.theme()))
            throw new IllegalArgumentException("Terminal colors changed elsewhere. Discard edits to reload this profile.");
        // A color named in the profile's name is followed for as long as the color is still the one its name gave it
        // ("Use default" for a name that names none). A color chosen by hand is someone's decision and stays.
        if (!handPicked.contains(p.id()) && p.theme().equals(selected.theme()) && p.theme().equals(Profile.seedPalette(p.name())))
            palette=Profile.seedPalette(name.getText());
        String effect=terminalEffect.getValue();
        if (Objects.equals(effect,selected.effect())) effect=p.effect();
        else if (!p.effect().equals(selected.effect()))
            throw new IllegalArgumentException("The terminal effect changed elsewhere. Discard edits to reload this profile.");
        UUID source=loginSource();
        return new Profile(p.id(),name.getText(),host.getText(),p.port(),device.getText(),
                source==null ? username.getText() : "",!kerberos() && source==null && automatic.isSelected(),
                !kerberos() && source==null && remember.isSelected(),p.codePage(),palette,effect,
                p.zoom(),p.keymap(),p.savedLayout(),source,authentication.getValue(),p.kerberosServer());
    }

    private static boolean hasPasswordTarget(Profile p) {
        return p.authentication()==Profile.Authentication.PASSWORD && p.rememberPassword() && !p.username().isEmpty();
    }

    private boolean retiresCredential(Profile p) {
        // A newly typed username is not evidence that a Windows credential already exists for it.
        return credentialOrigin!=null && p.authentication()==Profile.Authentication.PASSWORD
                && (!hasPasswordTarget(p) || !p.credentialTarget().equals(credentialOrigin.credentialTarget()));
    }

    private void autoSave() {
        if (loading || credentialSaving) return;
        draftError=""; loginChanges=false;
        try {
            Profile p=draft();
            boolean protectedLogin=retiresCredential(p);
            dirty=loginChanges=protectedLogin || password.getLength()!=0;
            if (protectedLogin) {
                // Still autosave name and device; keep the saved login and its endpoint together.
                Profile old=currentProfile();
                p=new Profile(old.id(),p.name(),old.host(),old.port(),p.device(),old.username(),old.automaticSignOn(),
                        old.rememberPassword(),old.codePage(),p.theme(),p.effect(),old.zoom(),old.keymap(),
                        old.savedLayout(),old.loginSource(),old.authentication(),old.kerberosServer());
            }
            applyProfile(p);
            refreshStatus();
        } catch (IllegalArgumentException ex) { problem(ex); }
    }

    private void applyProfile(Profile p) {
        if (p.equals(selected)) return;
        // Updating the list/model must not reload the text fields mid-keystroke (e.g. trailing space).
        loading=true;
        try {
            workspace.putProfile(p);
            int index=items.indexOf(selected);
            if (index>=0) items.set(index,p);
            list.getSelectionModel().select(p);
            String shown=Preferences.CUSTOM_COLOR.equals(terminalColors.getValue()) ? customTerminalColor : terminalColors.getValue();
            if (!Objects.equals(shown,p.theme())) loadTerminalColor(p.theme());
            terminalEffect.setValue(p.effect());
            selected=p;
        } finally { loading=false; }
        changed();
    }

    private void changed() {
        generation++;
        diskUnsaved=true;
        persist();
    }

    private void persist() {
        if (saving || !diskUnsaved || failedSave()) return;
        long written=generation;
        saving=true;
        refreshStatus();
        workspace.persistSettings(() -> {
            saving=false;
            diskUnsaved=written!=generation;
            if (diskUnsaved) { persist(); return; }
            refreshStatus();
        },message -> {
            saving=false;
            saveFailure=Objects.toString(message,"Could not write profiles.");
            refreshStatus();
        });
    }

    private boolean inPasswordEditor(Node node) {
        for (;node!=null;node=node.getParent()) if (node==passwordWrapper) return true;
        return false;
    }

    boolean commitLogin() {
        if (loading || credentialSaving || credentialFailure || failedSave() || !loginChanges) return false;
        try {
            Profile p=draft(),previous=currentProfile(),retired=retiresCredential(p) ? credentialOrigin : null;
            if (password.getLength()==0 && (retired==null || p.rememberPassword() || loginSource()!=null)) return false;
            workspace.validateProfile(p);
            if (password.getLength()>0 && !hasPasswordTarget(p))
                throw new IllegalArgumentException("Enter a username and enable Save password, or clear the password.");
            if (password.getLength()>128 || password.getText().chars().anyMatch(c -> c<32 || c>126))
                throw new IllegalArgumentException("Password must contain 1-128 printable ASCII characters.");
            if (password.getLength()>0 && p.host().isEmpty())
                throw new IllegalArgumentException("Enter the IBM i address before saving a password.");
            char[] secret=password.getText().toCharArray();
            setCredentialSaving(true);
            CompletableFuture.runAsync(() -> {
                try {
                    if (secret.length>0) workspace.credentials().write(p,secret);
                    if (retired!=null) workspace.credentials().delete(retired);
                } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
                finally { Arrays.fill(secret,'\0'); }
            }).whenComplete((unused,err) -> Ui.runLater(() -> {
                setCredentialSaving(false);
                try {
                    if (err!=null) {
                        credentialFailure=true;
                        throw new IllegalArgumentException("Login not saved: "+err.getCause().getMessage());
                    }
                    if (!previous.equals(currentProfile())) throw new IllegalArgumentException("Profile changed during login save. Review your edits.");
                    applyProfile(p);
                    refreshList(p); // Only clear the password after success.
                } catch (IllegalArgumentException ex) { problem(ex); }
            }));
            return true;
        } catch (IllegalArgumentException ex) { problem(ex); return false; }
    }

    private void setCredentialSaving(boolean value) {
        credentialSaving=value;
        for (Node n:List.of(name,host,device,loginFrom,authentication,list,add)) n.setDisable(value);
        setPaletteAvailability(workspace.appearanceSettings().custom().isPresent());
        terminalEffect.setDisable(value);
        updateLoginControls();
        refreshStatus();
    }

    private void problem(IllegalArgumentException ex) {
        dirty=true;
        draftError=ex.getMessage();
        if (draftError.startsWith("Device")) Ui.markInvalid(device,true);
        else if (draftError.startsWith("Username")) Ui.markInvalid(username,true);
        else if (draftError.startsWith("Profile name")) Ui.markInvalid(name,true);
        else if (draftError.contains("hostname")) Ui.markInvalid(host,true);
        refreshStatus();
    }
}
