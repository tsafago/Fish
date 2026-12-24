package fish.ui;

import java.util.*;
import javafx.beans.binding.Bindings;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.Stage;
import fish.model.*;

/** Validated edit buffer; Settings applies complete, conflict-free bindings automatically.
    Each action lists its key combinations as removable chips; a new one is recorded and added in one step. */
public final class KeyboardEditor extends BorderPane {
    public static final class ActionBindingRow {
        public final String scope;
        public final String action;
        public final SimpleStringProperty effective;
        ActionBindingRow(String scope,String action,String effective) {
            this.scope=scope;
            this.action=action;
            this.effective=new SimpleStringProperty(effective);
        }
    }

    private final Map<String,String> values=new LinkedHashMap<>();
    private final List<String> actions=new ArrayList<>(KeyBindings.defaultsByAction().keySet().stream()
            .filter(action -> !Shortcuts.SETTINGS_ALIASES.contains(action)).toList());
    private final ObservableList<ActionBindingRow> rowItems=FXCollections.observableArrayList();
    private final FilteredList<ActionBindingRow> filtered=new FilteredList<>(rowItems,r -> true);
    private final TableView<ActionBindingRow> table=new TableView<>(filtered);
    private final FlowPane chips=new FlowPane(6,6) {
        // Only as wide as its chips, so the row's leader runs right up to them; it wraps past the wrap length.
        @Override protected double computePrefWidth(double height) {
            double inset=snappedLeftInset()+snappedRightInset(),natural=inset;
            for (Node chip:getManagedChildren()) natural+=snapSizeX(chip.prefWidth(-1))+getHgap();
            return Math.min(Math.max(inset,natural-getHgap()),inset+getPrefWrapLength());
        }
    };
    private final Label title=SettingRows.nextSection("Key combinations");
    private final Label status=new Label(" ");
    private final TextField search=new TextField();
    private final Button record,restore,unbind;
    private final Workspace workspace;
    private KeyboardReference reference;
    private Runnable onDraftChanged=() -> {};

    public KeyboardEditor(Workspace workspace) {
        this.workspace=workspace;
        values.putAll(workspace.shortcutOverrides());
        for (String action:actions) {
            String scope=action.equals(KeyBindings.UNBOUND) ? "Terminal"
                    : KeyBindings.command(action).host()==null ? "Fish" : "Terminal";
            rowItems.add(new ActionBindingRow(scope,action,summary(text(action))));
        }

        TableColumn<ActionBindingRow,String> cScope=new TableColumn<>("Works in");
        cScope.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().scope));
        cScope.setMinWidth(84);
        cScope.setMaxWidth(84);

        TableColumn<ActionBindingRow,String> cAction=new TableColumn<>("Action");
        cAction.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().action));
        cAction.setPrefWidth(220);

        TableColumn<ActionBindingRow,String> cKeys=new TableColumn<>("Key combinations");
        cKeys.setCellValueFactory(d -> d.getValue().effective);
        cKeys.setPrefWidth(280);
        cKeys.setCellFactory(column -> new TableCell<>() {
            private final Label chip=new Label();
            {
                chip.getStyleClass().add("fish-key-chip");
            }

            @Override protected void updateItem(String value,boolean empty) {
                super.updateItem(value,empty);
                boolean present=!empty && value!=null;
                setText(present && value.equals("Unbound") ? value : null);
                chip.setText(present ? value : "");
                setGraphic(present && !value.equals("Unbound") ? chip : null);
                setTooltip(present ? new Tooltip(value) : null);
                setAccessibleText(present ? value : null);
            }
        });

        table.getColumns().setAll(List.of(cScope,cAction,cKeys));
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.getStyleClass().add("fish-settings-keys");
        table.setFixedCellSize(34);
        table.setMinHeight(33+3*table.getFixedCellSize());
        table.setPrefHeight(33+6*table.getFixedCellSize());
        table.setPlaceholder(new Label("No matching keyboard actions."));
        table.setAccessibleText("Application-wide Fish and host key actions");

        search.setAccessibleText("Find keyboard action");
        search.textProperty().addListener((o,a,val) -> {
            String query=val==null ? "" : val.strip().toLowerCase(Locale.ROOT);
            filtered.setPredicate(r -> query.isEmpty()
                    || (r.scope+" "+r.action+" "+r.effective.get()).toLowerCase(Locale.ROOT).contains(query));
            if (!query.isEmpty()) workspace.tutorialAction("keyboard-search");
        });

        HBox searchInput=Ui.searchBox(search,"Find action or key combination...");
        HBox.setHgrow(searchInput,Priority.ALWAYS);
        Button refBtn=Ui.button("Allowed keys and actions...",() -> {
            if (reference==null) reference=new KeyboardReference(owner(),this::selectAction);
            if (workspace.isShowing()) reference.show();
            workspace.tutorialAction("keyboard-reference");
        });
        Button migrated=Ui.button("Previous key combinations...",() ->
                Ui.message(owner(),KeyboardMigration.report(workspace.keyboardRecovery()),"Keyboard migration"));
        for (Button action:List.of(refBtn,migrated)) action.setMinWidth(Region.USE_PREF_SIZE);
        HBox topRow=new HBox(8,searchInput,refBtn,migrated);
        topRow.setAlignment(Pos.CENTER_LEFT);

        VBox topBox=new VBox(6,topRow);
        if (workspace.keyboardRecovery().containsKey("report")) {
            Label conflict=SettingRows.note("Migration retained conflicting old definitions. Review them below.");
            topBox.getChildren().add(conflict);
        }
        setTop(topBox);
        BorderPane.setMargin(topBox,new Insets(0,0,10,0));
        setCenter(table);

        chips.setAlignment(Pos.CENTER_RIGHT);
        chips.setAccessibleText("Key combinations for the selected action");
        chips.getStyleClass().add("fish-key-chips");

        // Recording is the whole of adding: the recorder's Add assigns the combination and Settings saves it.
        record=Ui.button("Record key combination...",this::recordCombination);
        record.setGraphic(Ui.icon("record",ColorRole.SELECTION_TEXT));
        record.getStyleClass().add("fish-primary-action");
        unbind=Ui.button("Remove all",() -> { if (selected()!=null) replaceKeys(""); });
        restore=Ui.button("Restore default",() -> {
            if (selected()==null) return;
            values.remove(selected());
            load();
            refreshRows();
            onDraftChanged.run();
        });
        for (Region action:List.of(record,unbind,restore)) action.setMinWidth(Region.USE_PREF_SIZE);

        table.getSelectionModel().selectedItemProperty().addListener((o,a,b) -> {
            load();
            if (selected()!=null) workspace.tutorialAction("keyboard-action");
        });

        HBox resets=new HBox(8,restore,unbind);
        resets.setAlignment(Pos.CENTER_RIGHT);
        HBox assigned=SettingRows.row(new Label("Assigned"),chips);
        chips.setMinWidth(Region.USE_PREF_SIZE);
        chips.setMaxWidth(Region.USE_PREF_SIZE);
        chips.prefWrapLengthProperty().bind(javafx.beans.binding.Bindings.max(120,assigned.widthProperty().multiply(.68)));
        status.setAccessibleText("Keyboard validation and default replacements");
        status.setWrapText(true);
        status.getStyleClass().add("fish-setting-note");

        VBox editor=new VBox(title,assigned,SettingRows.action("Add a key combination",record),
                SettingRows.action("Reset this action",resets),status);
        setBottom(editor);
        BorderPane.setMargin(editor,new Insets(6,0,0,0));

        refreshRows();
        if (!filtered.isEmpty()) table.getSelectionModel().select(0);
        else load();
    }

    private javafx.stage.Window owner() { return getScene()==null ? workspace.stage() : getScene().getWindow(); }

    private List<String> lines() {
        return selected()==null ? List.of() : text(selected()).lines().map(String::strip).filter(line -> !line.isEmpty()).toList();
    }

    /** Replaces every key combination of the selected action; one per line, empty to unbind. */
    public void replaceKeys(String text) {
        if (selected()==null) return;
        values.put(selected(),text==null ? "" : text.strip());
        load();
        refreshRows();
        onDraftChanged.run();
        try {
            KeyBindings.effective(values);
            if (text!=null && !text.isBlank()) workspace.tutorialAction("keyboard-binding");
        } catch (IllegalArgumentException ignored) {}
    }

    /** The selected action's combinations as stored: one per line. */
    public String keysText() { return selected()==null ? "" : text(selected()); }

    private void addKeys(String chord) {
        List<String> next=new ArrayList<>(lines());
        if (next.stream().noneMatch(chord::equalsIgnoreCase)) next.add(chord);
        replaceKeys(String.join("\n",next));
    }

    private void recordCombination() {
        String action=selected();
        if (action==null) return;
        Stage recorder=KeyRecorder.dialog(owner(),action,this::usage,chord -> { if (action.equals(selected())) add(chord); });
        recorder.showAndWait();
        record.requestFocus();
    }

    /** Adds one recorded key combination to the selected action, as the recorder's Add does. */
    public void add(KeyChord chord) { if (selected()!=null) addKeys(chord.toString()); }

    /** Who has a combination now, said before it is added. Empty when nobody does. */
    String usage(KeyChord chord) {
        String action=selected();
        try {
            Map<KeyChord,String> effective=KeyBindings.effective(values);
            String owner=effective.get(chord);
            if (owner==null) owner=effective.get(chord.standardIfUnknown());
            if (owner==null || action==null) return "";
            if (owner.equals(action)) return "Already a key combination for "+plain(action)+".";
            boolean chosen=values.containsKey(owner) && KeyChord.list(values.get(owner)).contains(chord);
            return chosen ? "Also assigned to "+plain(owner)+". If you add it here, one of the two has to be removed."
                    : "Used by "+plain(owner)+". Adding it here moves it to "+plain(action)+".";
        } catch (IllegalArgumentException e) { return ""; }
    }

    /** A command's name as it reads inside a sentence, without the dots that mark a menu item opening a window. */
    private static String plain(String command) { return command.endsWith("...") ? command.substring(0,command.length()-3) : command; }

    private Node chip(String line) {
        String shown;
        try { shown=AppCommand.describeStroke(line); }
        catch (IllegalArgumentException e) { shown=line; }
        Label label=new Label(shown);
        Button remove=Ui.iconButton("Remove "+shown,"close",ColorRole.MUTED,() -> {
            List<String> next=new ArrayList<>(lines());
            next.remove(line);
            replaceKeys(String.join("\n",next));
            record.requestFocus();
        });
        remove.getStyleClass().add("fish-chip-remove");
        remove.setMinSize(18,18);
        remove.setPrefSize(18,18);
        HBox chip=new HBox(2,label,remove);
        chip.setAlignment(Pos.CENTER_LEFT);
        chip.getStyleClass().addAll("fish-key-chip","fish-key-chip-editable");
        return chip;
    }

    public void setOnDraftChanged(Runnable listener) { this.onDraftChanged=Objects.requireNonNull(listener); }
    public TableView<ActionBindingRow> actionTable() { return table; }
    public Button recordButton() { return record; }
    public FlowPane chipPane() { return chips; }
    public TextField searchField() { return search; }

    private void refreshRows() {
        try {
            Map<KeyChord,String> effective=KeyBindings.effective(values);
            for (int n=0;n<actions.size();n++) {
                String action=actions.get(n);
                String actual=action.equals(KeyBindings.UNBOUND) ? values.getOrDefault(action,"")
                        : KeyChord.text(KeyChord.list(text(action)).stream()
                                .filter(key -> action.equals(effective.get(key))).toList());
                rowItems.get(n).effective.set(summary(actual));
            }
        } catch (IllegalArgumentException e) {
            if (selected()!=null) {
                int idx=actions.indexOf(selected());
                if (idx>=0) rowItems.get(idx).effective.set("Invalid draft");
            }
        }
    }

    private String selected() {
        ActionBindingRow sel=table.getSelectionModel().getSelectedItem();
        return sel==null ? null : sel.action;
    }

    public void selectAction(String action) {
        search.setText("");
        for (int i=0;i<filtered.size();i++) {
            if (filtered.get(i).action.equals(action)) {
                table.getSelectionModel().select(i);
                table.scrollTo(i);
                record.requestFocus();
                return;
            }
        }
        throw new IllegalArgumentException("Unknown keyboard action: "+action);
    }

    private String text(String action) { return values.getOrDefault(action,KeyBindings.defaultText(action)); }

    private static String summary(String text) {
        try { return text.isBlank() ? "Unbound" : AppCommand.describeStroke(text); }
        catch (IllegalArgumentException e) { return text.replace('\n',';'); }
    }

    private void load() {
        boolean none=selected()==null;
        title.setText(none ? "Key combinations" : selected());
        List<String> current=lines();
        chips.getChildren().clear();
        if (current.isEmpty()) {
            Label empty=SettingRows.note(none ? "Select an action" : "No key combination");
            chips.getChildren().add(empty);
        } else for (String line:current) chips.getChildren().add(chip(line));
        for (Node control:List.of(record,restore)) control.setDisable(none);
        unbind.setDisable(none || current.isEmpty());
        describe();
    }

    private void describe() {
        try {
            KeyBindings.effective(values);
            List<String> claims=KeyBindings.defaultClaims(values);
            status.setText(claims.isEmpty() ? " " : "Default replacements: "+claims.size()+" (hover for details)");
            status.setTooltip(claims.isEmpty() ? null : new Tooltip(String.join("; ",claims)));
            Ui.role(status,"muted");
            Ui.markInvalid(chips,false);
        } catch (IllegalArgumentException e) {
            status.setText(e.getMessage());
            status.setTooltip(new Tooltip(e.getMessage()));
            Ui.role(status,"error");
            Ui.markInvalid(chips,true);
        }
    }

    public Map<String,String> draft() { KeyBindings.effective(values); return KeyBindings.normalize(values); }

    public void reload(Map<String,String> saved) {
        values.clear(); values.putAll(saved); load(); refreshRows(); describe();
    }

    public Node tutorialTarget(String control) {
        return switch (control) {
            case "search" -> search;
            case "keys","record" -> record;
            default -> table;
        };
    }

    public boolean dirty(Map<String,String> saved) {
        try { return !draft().equals(saved); }
        catch (IllegalArgumentException e) { return true; }
    }
}
