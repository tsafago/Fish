package fish.ui;

import java.util.UUID;
import java.util.function.UnaryOperator;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import fish.LayoutShortcuts;
import fish.model.SavedLayout;

/** Explicit operations on window shortcuts, independent of Settings autosave and keyboard bindings. */
final class DesktopShortcutForm extends VBox {
    final TextField name=new TextField();
    final CheckBox autostart=new CheckBox("Open this shortcut when I sign in to Windows");
    final Button create;
    final Label status=feedback();
    private final Workspace owner;
    private Workspace source;
    private boolean switchingWindow;
    final ListView<SavedLayout> list=new ListView<>();
    final CheckBox signIn=new CheckBox("Open at Windows sign-in");
    private final VBox management=new VBox(6);
    private final Label empty=new Label("No saved shortcuts yet.");
    private final Label result=feedback();

    DesktopShortcutForm(Workspace workspace) {
        super(20);
        owner=source=workspace;
        name.setText(defaultName());
        name.textProperty().addListener((o,old,value) -> {
            if (!switchingWindow && !value.isBlank()) owner.tutorialAction("shortcut-named");
        });
        create=Ui.button("Create desktop shortcut",() -> {
            setDisable(true);
            message(status,"Exporting shortcut…",false);
            source().exportDesktopShortcut(name.getText(),autostart.isSelected(),file -> {
                setDisable(false); refresh();
                list.getSelectionModel().selectLast();
                message(status,"Created "+file.getFileName()+" on your Desktop."
                        +(LayoutShortcuts.areDesktopIconsHidden() ? " To see it, turn on Show desktop icons in Windows." : ""),false);
                owner.tutorialAction("shortcut-created");
            },error -> { setDisable(false); message(status,"Shortcut not created: "+error,true); });
        });
        create.getStyleClass().addAll("fish-shortcut-create","fish-primary-action");

        list.setAccessibleText("Saved shortcuts");
        list.setFixedCellSize(35);
        list.setCellFactory(ignored -> new ListCell<>() {
            private final Label title=new Label();
            private final Label atSignIn=new Label("At sign-in");
            private final HBox row=new HBox(8,title,atSignIn);
            {
                title.setMinWidth(0);
                title.setMaxWidth(Double.MAX_VALUE);
                title.getStyleClass().add("fish-setting-label");
                HBox.setHgrow(title,Priority.ALWAYS);
                row.setAlignment(Pos.CENTER_LEFT);
                row.prefWidthProperty().bind(widthProperty().subtract(20));
                atSignIn.getStyleClass().add("fish-shortcut-sign-in");
                atSignIn.managedProperty().bind(atSignIn.visibleProperty());
            }
            @Override protected void updateItem(SavedLayout value,boolean empty) {
                super.updateItem(value,empty);
                if (empty || value==null) {
                    setGraphic(null);
                    setAccessibleText(null);
                } else {
                    title.setText(value.name());
                    atSignIn.setVisible(value.autostart());
                    setGraphic(row);
                    setAccessibleText(value.name()+(value.autostart() ? ", opens at Windows sign-in" : ""));
                }
            }
        });
        list.getSelectionModel().selectedItemProperty().addListener((o,old,value) -> {
            signIn.setSelected(value!=null && value.autostart());
            management.setVisible(value!=null);
            result.setVisible(false);
        });
        signIn.setOnAction(e -> {
            boolean enabled=signIn.isSelected();
            edit(selected(),s -> s.withAutostart(enabled),enabled ? "Windows sign-in enabled." : "Windows sign-in disabled.");
        });
        Button replace=Ui.button("Use current layout…",() -> {
            SavedLayout s=selected();
            if (s!=null && confirm("Replace shortcut layout","Replace the pane arrangement in “"+s.name()+"” with this window?","Replace layout"))
                edit(s,old -> source().captureShortcut(old.id(),old.name(),old.autostart()),"Saved the current window.");
        });
        Button rename=Ui.button("Rename…",() -> {
            SavedLayout s=selected(); if (s==null) return;
            TextField field=new TextField(s.name()); field.selectAll();
            Label prompt=new Label("Shortcut name"); prompt.setLabelFor(field);
            if (Ui.form(getScene().getWindow(),"Rename shortcut",new VBox(6,prompt,field),"Rename"))
                edit(s,old -> old.renamed(field.getText()),"Shortcut renamed.");
        });
        Button delete=Ui.button("Delete…",() -> {
            SavedLayout s=selected();
            if (s!=null && confirm("Delete shortcut","Delete “"+s.name()+"” and its Desktop and Startup links? Open windows won't change.","Delete"))
                edit(s,old -> null,"Shortcut deleted.");
        });
        Ui.role(delete,"error");
        management.getChildren().addAll(signIn,new FlowPane(8,6,replace,rename,delete));
        Ui.role(empty,"muted");
        Label help=new Label("Reopen this window’s panes from your Desktop."); Ui.role(help,"muted"); help.setWrapText(true);
        Label nameLabel=new Label("Shortcut name");
        nameLabel.getStyleClass().add("fish-setting-label");
        nameLabel.setLabelFor(name);
        name.setAccessibleText(nameLabel.getText());
        name.setMaxWidth(Double.MAX_VALUE);
        HBox nameActions=new HBox(8,name,create);
        nameActions.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(name,Priority.ALWAYS);
        name.setMinWidth(0);
        create.setMinWidth(Region.USE_PREF_SIZE);
        autostart.getStyleClass().add("fish-setting-label");
        signIn.getStyleClass().add("fish-setting-label");
        Label currentTitle=Preferences.section("Current window");
        Label savedTitle=Preferences.section("Saved shortcuts");
        for (Label heading:java.util.List.of(currentTitle,savedTitle)) heading.getStyleClass().add("fish-shortcut-section");
        VBox intro=new VBox(4,currentTitle,help);
        VBox createForm=new VBox(8,new VBox(4,nameLabel,nameActions),autostart,status);
        VBox current=new VBox(12,intro,createForm);
        VBox saved=new VBox(6,savedTitle,empty,list,management,result);
        create.prefHeightProperty().bind(name.heightProperty());
        for (VBox section:java.util.List.of(current,saved)) section.setMaxWidth(680);
        getChildren().addAll(current,saved);
        for (var node:java.util.List.of(empty,list,management)) node.managedProperty().bind(node.visibleProperty());
        refresh();
    }

    private Workspace source() { return source.closing() ? owner : source; }
    private String defaultName() {
        return source().sessionPanes().size()==1 && source().active()!=null ? source().active().profile().name() : "Work panes";
    }
    void window(Workspace workspace) {
        if (source==workspace) return;
        boolean useDefault=name.getText().equals(defaultName());
        source=workspace;
        if (useDefault) {
            switchingWindow=true;
            try { name.setText(defaultName()); } finally { switchingWindow=false; }
        }
    }
    private boolean confirm(String title,String question,String action) {
        Label text=new Label(question); text.setWrapText(true);
        return Ui.form(getScene().getWindow(),title,text,action);
    }
    private SavedLayout selected() { return list.getSelectionModel().getSelectedItem(); }
    void refresh() {
        var saved=owner.savedLayouts();
        if (!list.getItems().equals(saved)) {
            UUID id=selected()==null ? null : selected().id();
            int index=Math.max(0,list.getSelectionModel().getSelectedIndex());
            list.getItems().setAll(saved);
            if (!saved.isEmpty()) list.getSelectionModel().select(saved.stream().filter(s -> s.id().equals(id))
                    .findFirst().orElse(saved.get(Math.min(index,saved.size()-1))));
        }
        empty.setVisible(saved.isEmpty()); list.setVisible(!saved.isEmpty()); management.setVisible(selected()!=null);
        list.setPrefHeight(Math.min(4,Math.max(1,saved.size()))*list.getFixedCellSize()+4);
    }
    private void edit(SavedLayout before,UnaryOperator<SavedLayout> mutation,String success) {
        if (before==null) return;
        setDisable(true); message(result,"Saving…",false);
        source().editShortcut(before,mutation,change -> {
            setDisable(false); refresh();
            message(result,change.warning().isEmpty() ? success : change.warning(),!change.warning().isEmpty());
        },error -> {
            setDisable(false); refresh(); signIn.setSelected(selected()!=null && selected().autostart());
            message(result,"Shortcut not changed: "+error,true);
        });
    }
    private static Label feedback() {
        Label label=new Label(); label.setWrapText(true);
        label.setVisible(false); label.managedProperty().bind(label.visibleProperty()); return label;
    }
    private static void message(Label label,String text,boolean failed) {
        Ui.role(label,failed ? "error" : "muted");
        label.setText(text); label.setVisible(true);
    }
}
