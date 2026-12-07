package fish.ui;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import javafx.beans.binding.Bindings;
import javafx.beans.value.ChangeListener;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.*;
import fish.model.Profile;

public final class ProfilesEditor extends BorderPane {
    private final ComboBox<String> terminalColors=new ComboBox<>(Preferences.paletteOptions(true));
    private final ComboBox<String> terminalEffect=new ComboBox<>(FXCollections.observableArrayList(Profile.EFFECTS));
    private final PrimaryColorBar terminalHue=new PrimaryColorBar(this::terminalColorChanged);
    private String customTerminalColor;
    private final Workspace workspace;
    private final Runnable close;
    private final ObservableList<Profile> items=FXCollections.observableArrayList();
    private final ListView<Profile> list=new ListView<>(items);
    private final TextField name=new TextField(),host=new TextField();
    private final TextField device=new TextField(),username=new TextField();
    private final PasswordField password=new PasswordField();
    private final HBox passwordWrapper;
    private final ComboBox<Profile.Authentication> authentication=new ComboBox<>(FXCollections.observableArrayList(Profile.Authentication.values()));
    private final Label usernameLabel,passwordLabel,loginLabel;
    private final CheckBox automatic=new CheckBox("Automatic sign-in");
    private final CheckBox remember=new CheckBox("Save password");
    private final ComboBox<Object> loginFrom=new ComboBox<>();
    private final GridPane connection=new GridPane();
    private final Label error=new Label(" ");
    private final Label transport=new Label();
    private final Button retry,done,use,discard,add;
    private final Set<UUID> seedColors=new HashSet<>();
    private Profile selected,credentialOrigin;
    private boolean loading,dirty,loginChanges,saving,credentialSaving,credentialFailure,passwordModeInitialized;
    private long generation;
    private boolean diskUnsaved,closing;
    private Profile connectAfterSave;
    private String saveFailure="",draftError="";
    private Runnable onDraftChanged=() -> {};

    public ProfilesEditor(Workspace workspace,Profile initial,boolean embedded,Runnable close) {
        this.workspace=workspace;
        this.close=close;
        items.setAll(workspace.profileList());

        list.getSelectionModel().setSelectionMode(SelectionMode.SINGLE);
        list.setAccessibleText("Saved workstation profiles");
        list.setFixedCellSize(embedded ? 42 : 28);
        list.setCellFactory(ignored -> new ListCell<>() {
            private final Label label=new Label();
            private final Label address=new Label();
            private final Button remove=Ui.button("×",() -> { if (getItem()!=null) delete(getItem()); });
            private final Region identity=embedded ? new VBox(1,label,address) : label;
            private final HBox row=new HBox(5,identity,remove);
            {
                row.setAlignment(Pos.CENTER_LEFT);
                identity.setMinWidth(0);
                identity.setMaxWidth(Double.MAX_VALUE);
                HBox.setHgrow(identity,Priority.ALWAYS);
                if (embedded) label.getStyleClass().add("fish-setting-label");
                address.getStyleClass().add("fish-profile-address");
                remove.getStyleClass().add("fish-icon-button");
                remove.setMinSize(23,22);
                remove.setTooltip(new Tooltip("Delete profile"));
                remove.visibleProperty().bind(Bindings.createBooleanBinding(() ->
                        !isEmpty() && (isHover() || remove.isFocused()
                        || (list.isFocused() && getIndex()==list.getFocusModel().getFocusedIndex())),
                        emptyProperty(),hoverProperty(),remove.focusedProperty(),list.focusedProperty(),
                        indexProperty(),list.getFocusModel().focusedIndexProperty()));
            }
            @Override protected void updateItem(Profile value,boolean empty) {
                super.updateItem(value,empty);
                setGraphic(empty || value==null ? null : row);
                if (!empty && value!=null) {
                    label.setText(value.name());
                    if (embedded) address.setText(value.host().isBlank() ? "No address set" : value.host());
                    remove.setAccessibleText("Delete "+value.name());
                }
            }
        });

        add=Ui.button(embedded ? "New profile" : "New",() -> addProfile(false));
        add.setMaxWidth(Double.MAX_VALUE);
        add.setAlignment(Pos.CENTER);

        list.addEventFilter(KeyEvent.KEY_PRESSED,e -> {
            if (e.isControlDown() && e.getCode()==KeyCode.UP) { move(-1); e.consume(); }
            else if (e.isControlDown() && e.getCode()==KeyCode.DOWN) { move(1); e.consume(); }
            else if (e.getCode()==KeyCode.DELETE) { delete(); e.consume(); }
        });

        BorderPane sidebar=new BorderPane();
        if (embedded) {
            sidebar.prefWidthProperty().bind(Bindings.min(235,Bindings.max(135,Bindings.createDoubleBinding(
                    () -> (getWidth()-getInsets().getLeft()-getInsets().getRight())*.30,
                    widthProperty(),insetsProperty()))));
            list.getStyleClass().add("fish-profile-list");
            list.prefHeightProperty().bind(Bindings.min(8,Bindings.max(1,Bindings.size(items))).multiply(list.getFixedCellSize()).add(4));
            list.setMinHeight(0);
            VBox picker=new VBox(8,list,add);
            picker.getStyleClass().add("fish-profile-picker");
            sidebar.setTop(picker);
        } else {
            sidebar.setPrefWidth(190);
            sidebar.setCenter(list);
            sidebar.setBottom(add);
            BorderPane.setMargin(add,new Insets(8,0,0,0));
        }

        connection.setHgap(12); connection.setVgap(embedded ? 0 : 10);
        connection.setPadding(embedded ? new Insets(0,12,12,4) : new Insets(8));
        if (embedded) connection.getStyleClass().add("fish-profile-grid");
        ColumnConstraints col0=new ColumnConstraints(125);
        if (embedded) col0.setPercentWidth(40);
        ColumnConstraints col1=new ColumnConstraints(); col1.setHgrow(Priority.ALWAYS);
        connection.getColumnConstraints().addAll(col0,col1);

        authentication.setMaxWidth(Double.MAX_VALUE);
        loginFrom.setMaxWidth(Double.MAX_VALUE);

        int row=0;
        field(connection,row++,"Profile name",name);
        field(connection,row++,"IBM i address",host);
        field(connection,row++,"Device name",device);
        device.setTooltip(new Tooltip("Optional. Leave blank to let IBM i assign a device name."));
        terminalColors.setMaxWidth(Double.MAX_VALUE);
        terminalColors.setCellFactory(list -> Preferences.newPaletteCell());
        terminalColors.setButtonCell(Preferences.newPaletteCell());
        terminalColors.setTooltip(new Tooltip("Use default follows the Default terminal color in Appearance. Some custom app themes supply their own terminal colors."));
        setPaletteAvailability(Ui.customTheme());
        terminalHue.hue.setAccessibleText("Custom terminal hue");
        if (!embedded) {
            field(connection,row++,"Terminal color",terminalColors);
            fieldNode(connection,row++,"Custom hue",terminalHue,terminalHue.hue);
        }
        terminalColors.valueProperty().addListener((o,old,value) -> {
            if (loading || value==null) return;
            seedColors.remove(selected.id());
            if (Preferences.CUSTOM_COLOR.equals(value)) {
                if (customTerminalColor==null) customTerminalColor=Profile.formatCustomColor(
                        HostPalette.primaryPreviewRgb(selected.terminalPalette(workspace.appearanceSettings())));
            }
            syncTerminalHue();
            autoSave();
        });
        terminalHue.hue.pressedProperty().addListener((o,was,pressed) -> {
            if (!pressed && Preferences.CUSTOM_COLOR.equals(terminalColors.getValue())) autoSave();
        });
        terminalEffect.setMaxWidth(Double.MAX_VALUE);
        if (!embedded) field(connection,row++,"Terminal effect",terminalEffect);
        terminalEffect.valueProperty().addListener((o,old,value) -> { if (value!=null) autoSave(); });
        field(connection,row++,"Sign in with",authentication);
        transport.setWrapText(true);
        transport.setMaxWidth(Double.MAX_VALUE);
        Ui.role(transport,"muted");
        wide(connection,row++,transport);
        loginLabel=field(connection,row++,"Use login from",loginFrom);
        usernameLabel=field(connection,row++,"Username",username);
        wide(connection,row++,automatic);
        wide(connection,row++,remember);
        password.setTooltip(new Tooltip("Leave blank to keep a saved password. Automatic sign-in supports 1-128 printable ASCII characters."));
        passwordWrapper=Ui.revealablePassword(password);
        passwordLabel=fieldNode(connection,row++,"Password",passwordWrapper,password);
        if (embedded) {
            field(connection,row++,"Terminal color",terminalColors);
            fieldNode(connection,row++,"Custom hue",terminalHue,terminalHue.hue);
            field(connection,row,"Terminal effect",terminalEffect);
        }

        ScrollPane connectionScroll=new ScrollPane(connection);
        connectionScroll.setFitToWidth(true);
        connectionScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);

        BorderPane body=new BorderPane();
        if (!embedded) body.setPadding(new Insets(8));
        body.setLeft(sidebar);
        BorderPane.setMargin(sidebar,new Insets(0,embedded ? 16 : 12,0,0));
        body.setCenter(connectionScroll);

        Ui.role(error,"error");
        retry=Ui.button("Retry",() -> {
            if (failedSave()) { saveFailure=""; persist(); }
            else { credentialFailure=false; commitLogin(); }
        });
        discard=Ui.button("Discard edits",() -> { if (discardChanges()) refreshList(currentOrFirst()); });
        done=Ui.button("Done",this::dismiss);
        done.setDefaultButton(!embedded);
        use=Ui.button("Connect",this::connect);

        BorderPane bottom=new BorderPane();
        bottom.setPadding(embedded ? new Insets(8,0,0,0) : new Insets(4,8,8,8));
        bottom.setCenter(error);
        BorderPane.setAlignment(error,Pos.CENTER_LEFT);
        HBox buttons=new HBox(6,discard,retry);
        if (!embedded) buttons.getChildren().addAll(done,use);
        buttons.setAlignment(Pos.CENTER_RIGHT);
        bottom.setRight(buttons);
        error.setWrapText(true);

        setCenter(body);
        setBottom(bottom);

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

    public void setOnDraftChanged(Runnable listener) { this.onDraftChanged=Objects.requireNonNull(listener); }
    public Button doneButton() { return done; }
    public Button retryButton() { return retry; }
    public Button addButton() { return add; }
    public ListView<Profile> profileListView() { return list; }
    public TextField nameField() { return name; }
    public TextField hostField() { return host; }
    public TextField deviceField() { return device; }
    public TextField usernameField() { return username; }
    public PasswordField passwordField() { return password; }
    public ComboBox<String> terminalColorCombo() { return terminalColors; }
    public ComboBox<String> terminalEffectCombo() { return terminalEffect; }
    public Slider terminalColorHue() { return terminalHue.hue; }
    public ComboBox<Profile.Authentication> authenticationCombo() { return authentication; }
    public CheckBox automaticCheck() { return automatic; }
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
        for (Node node:List.of(terminalColors,terminalHue))
            node.setDisable(credentialSaving || customTheme);
    }

    private void terminalColorChanged(String hex) {
        if (loading) return;
        seedColors.remove(selected.id());
        customTerminalColor=hex;
        if (!Preferences.CUSTOM_COLOR.equals(terminalColors.getValue())) {
            loading=true;
            try { terminalColors.setValue(Preferences.CUSTOM_COLOR); }
            finally { loading=false; }
        }
        if (!terminalHue.hue.isPressed()) autoSave();
    }

    private void loadTerminalColor(String value) {
        customTerminalColor=Profile.isCustomColor(value) ? value : null;
        terminalColors.setValue(customTerminalColor!=null ? Preferences.CUSTOM_COLOR : value);
        syncTerminalHue();
    }

    private void syncTerminalHue() {
        String value=terminalColors.getValue();
        String palette=Profile.INHERIT_PALETTE.equals(value) ? workspace.appearanceSettings().terminalPalette() : value;
        terminalHue.setColor(Preferences.CUSTOM_COLOR.equals(value) ? customTerminalColor
                : Profile.formatCustomColor(HostPalette.primaryPreviewRgb(palette)));
    }

    public void focusName() { name.requestFocus(); }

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

    public Node tutorialTarget(int step) {
        if (step==0) return list;
        if (step>=3) return done;
        return step==1 ? host : kerberos() ? authentication : automatic;
    }

    public String tutorialSignInText() {
        if (kerberos()) return "Kerberos uses your Windows sign-in. No password to type or save. Connect requests a ticket for this IBM i. Terminal traffic is still unencrypted.";
        if (loginSource()!=null) return "This profile uses the selected login. Its username and saved password come from there; no need to enter them again.";
        return "For automatic sign-in, enable both options and enter your password. It saves when you leave the password field. Plain TCP is unencrypted.";
    }

    public boolean kerberos() { return authentication.getValue()==Profile.Authentication.KERBEROS; }

    public String tutorialConnectionText() {
        return "Check the host address and give the profile a name you'll recognize. Device is optional.";
    }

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
        boolean showLoginFrom=sources.size()>1;
        loginFrom.setVisible(showLoginFrom); loginFrom.setManaged(showLoginFrom);
        loginLabel.setVisible(showLoginFrom); loginLabel.setManaged(showLoginFrom);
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

    private UUID loginSource() { return !kerberos() && loginFrom.getValue() instanceof Profile source ? source.id() : null; }

    private void updateLoginControls() {
        boolean independent=loginSource()==null;
        boolean windows=kerberos();
        transport.setText("This connection is not encrypted. Passwords and terminal traffic can be read in transit.");
        transport.setVisible(!windows);
        transport.setManaged(!windows);
        for (Node input:List.of(username,passwordWrapper,automatic,remember)) {
            input.setDisable(windows || credentialSaving || !independent);
            input.setVisible(!windows);
            input.setManaged(!windows);
        }
        password.setDisable(windows || credentialSaving || !independent);
        usernameLabel.setVisible(!windows); usernameLabel.setManaged(!windows);
        passwordLabel.setVisible(!windows); passwordLabel.setManaged(!windows);
        boolean showLogin=!windows && loginFrom.getItems().size()>1;
        loginFrom.setVisible(showLogin); loginFrom.setManaged(showLogin);
        loginLabel.setVisible(showLogin); loginLabel.setManaged(showLogin);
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
        retry.setVisible(failed || credentialFailure); retry.setManaged(retry.isVisible());
        retry.setDisable(credentialSaving);
        discard.setVisible(dirty); discard.setManaged(dirty);
        discard.setDisable(credentialSaving);
        onDraftChanged.run();
    }

    private boolean discardChanges() {
        return !dirty || Ui.confirm(getScene()==null ? workspace.stage() : getScene().getWindow(),
                "Discard only unsaved profile edits? Already saved changes stay applied.","Unsaved edits");
    }

    public void dismiss() {
        connectAfterSave=null;
        if (!credentialFailure) commitLogin();
        if (saving()) { closing=true; return; }
        closing=false;
        if (failedSave() && !Ui.confirm(getScene().getWindow(),
                "The profile could not be saved to disk. Close without saving?","Profile not saved")) return;
        if (discardChanges()) close.run();
    }

    public void addProfile(boolean copy) {
        if (commitLogin() || credentialSaving || !discardChanges()) return;
        Profile profile=copy ? workspace.connectionProfile(selected).duplicate() : Profile.createKerberos("New workstation");
        try {
            loading=true;
            workspace.putProfile(profile);
            if (!copy) seedColors.add(profile.id());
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
        if (commitLogin() || credentialSaving || !discardChanges()) return;
        try {
            workspace.validateDeleteProfile(target.id());
            if (!Ui.confirm(getScene()==null ? workspace.stage() : getScene().getWindow(),
                    "Delete \""+target.name()+"\"?\nPanes using it will disconnect and select another profile. Saved passwords are kept.","Delete profile")) return;
            workspace.deleteProfile(target.id());
            seedColors.remove(target.id());
            refreshList(currentOrFirst());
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
        if (seedColors.contains(p.id()) && p.theme().equals(selected.theme())) palette=Profile.seedPalette(name.getText());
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
            finishIfReady();
        },message -> {
            saving=false; closing=false; connectAfterSave=null;
            saveFailure=Objects.toString(message,"Could not write profiles.");
            refreshStatus();
        });
    }

    private void finishIfReady() {
        if (saving() || failedSave()) return;
        if (closing) dismiss();
        else if (connectAfterSave!=null) {
            Profile requested=connectAfterSave;
            connectAfterSave=null;
            if (requested.equals(selected)) connect();
        }
    }

    private void connect() {
        if (!credentialFailure && commitLogin()) { connectAfterSave=selected; return; }
        if (dirty || failedSave()) { refreshStatus(); return; }
        Profile login=workspace.loginProfile(selected);
        if (login.automaticSignOn() && login.username().isEmpty()) {
            draftError="Enter a username for automatic sign-in, or turn it off.";
            refreshStatus(); return;
        }
        if (saving()) { connectAfterSave=selected; return; }
        close.run();
        workspace.useProfile(selected);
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
                    if (connectAfterSave!=null && connectAfterSave.equals(previous)) connectAfterSave=p;
                    applyProfile(p);
                    refreshList(p); // Only clear the password after success.
                    finishIfReady();
                } catch (IllegalArgumentException ex) { closing=false; connectAfterSave=null; problem(ex); }
            }));
            return true;
        } catch (IllegalArgumentException ex) { problem(ex); return false; }
    }

    private void setCredentialSaving(boolean value) {
        credentialSaving=value;
        for (Node n:List.of(name,host,device,loginFrom,authentication,list,add,done,use)) n.setDisable(value);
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

    private static Label field(GridPane grid,int row,String text,Control control) {
        return fieldNode(grid,row,text,control,control);
    }

    private static Label fieldNode(GridPane grid,int row,String text,Node container,Control target) {
        Label label=new Label(text);
        label.setLabelFor(target);
        if (grid.getStyleClass().contains("fish-profile-grid")) {
            label.setWrapText(true);
            GridPane.setMargin(label,new Insets(0,0,8,0));
            GridPane.setMargin(container,new Insets(0,0,8,0));
        }
        grid.add(label,0,row);
        grid.add(container,1,row);
        return label;
    }

    private static void wide(GridPane grid,int row,Node node) {
        if (grid.getStyleClass().contains("fish-profile-grid") && GridPane.getMargin(node)==null)
            GridPane.setMargin(node,new Insets(0,0,8,0));
        grid.add(node,0,row,2,1);
    }
}
