package fish.ui;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.DirectoryChooser;
import javafx.stage.Stage;
import javafx.stage.Window;
import fish.model.UpdateSettings;
import fish.update.Updates;

/**
 * Where Fish gets its updates: GitHub releases, or a folder a person names. It is reached by holding Check for
 * updates down, not from a menu, because almost nobody needs it. A folder is accepted only once Fish has read it;
 * nothing here ever runs or copies a release.
 */
final class UpdateSourceDialog {
    static final String GITHUB="GitHub releases",FOLDER="A folder";
    /** Both rows' controls are this wide, so a path has room and the two line up. */
    private static final double CONTROL=400;
    final Stage stage;
    final ComboBox<String> source=new ComboBox<>(FXCollections.observableArrayList(GITHUB,FOLDER));
    final TextField folder=new TextField();
    final Button browse,save,cancel;
    final Label status=new Label(" ");
    private final HBox folderRow;
    private final Updates service;
    private final Consumer<String> accept;
    private Updates.Cancel looking;

    /** {@code accept} receives the folder to use from now on, or an empty string for GitHub. */
    UpdateSourceDialog(Window owner,Updates service,String current,Consumer<String> accept) {
        this.service=service; this.accept=accept;
        stage=Ui.dialogStage(owner,"Update source",true);
        source.setPrefWidth(CONTROL);
        source.setValue(current.isEmpty() ? GITHUB : FOLDER);
        folder.setText(current);
        folder.setPromptText("C:\\Fish updates or \\\\server\\share\\Fish updates");
        folder.setAccessibleText("Update folder");
        HBox.setHgrow(folder,Priority.ALWAYS);
        browse=Ui.button("Browse...",this::browse);
        browse.setMinWidth(Region.USE_PREF_SIZE);
        HBox place=new HBox(8,folder,browse);
        place.setAlignment(Pos.CENTER_LEFT);
        place.setPrefWidth(CONTROL);
        folderRow=SettingRows.row("Folder",place,folder);
        Label note=SettingRows.note("An update folder holds one folder for each version, named like 0.11.1, with that version's setup program "
                +"and its release.json inside. While a folder is chosen Fish looks for updates only there and never on GitHub.");
        VBox rows=new VBox(SettingRows.row("Get updates from",source),folderRow,note);

        status.setWrapText(true);
        status.setMinHeight(34);
        status.getStyleClass().add("fish-setting-note");
        status.setAccessibleText("Update source status");
        status.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(status,Priority.ALWAYS);
        cancel=Ui.button("Cancel",this::dismiss);
        save=Ui.button("Save",this::save);
        save.setDefaultButton(true);
        HBox actions=new HBox(8,status,cancel,save);
        actions.setAlignment(Pos.CENTER_RIGHT);

        BorderPane wrapper=new BorderPane();
        wrapper.getStyleClass().add("fish-settings");
        wrapper.setPadding(new Insets(4,16,16,16));
        wrapper.setCenter(rows);
        wrapper.setBottom(actions);
        BorderPane.setMargin(actions,new Insets(12,0,0,0));
        Ui.decorateDialog(stage,wrapper,this::dismiss,660,252);

        source.valueProperty().addListener((o,was,value) -> chosen());
        folder.textProperty().addListener((o,was,value) -> { Ui.markInvalid(folder,false); note(" ",false); });
        stage.setOnShown(e -> (FOLDER.equals(source.getValue()) ? folder : source).requestFocus());
        chosen();
    }

    private void chosen() {
        boolean named=FOLDER.equals(source.getValue());
        folder.setDisable(!named || looking!=null);
        browse.setDisable(!named || looking!=null);
        Ui.markInvalid(folder,false);
        note(" ",false);
    }

    private void note(String text,boolean problem) {
        status.setText(text);
        status.setTooltip(text.isBlank() ? null : new Tooltip(text));
        Ui.role(status,problem ? "error" : "muted");
    }

    private void browse() {
        DirectoryChooser chooser=new DirectoryChooser();
        chooser.setTitle("Choose the Fish update folder");
        String typed=path();
        // Only a folder on a drive is offered as the starting place: asking a network that is away can hold the window up.
        if (typed.matches("[A-Za-z]:[\\\\/].*")) {
            File start=new File(typed);
            if (start.isDirectory()) chooser.setInitialDirectory(start);
        }
        File picked=chooser.showDialog(stage);
        if (picked!=null) folder.setText(picked.getAbsolutePath());
    }

    /** What is typed, without the quotation marks a path copied from Explorer arrives in. */
    private String path() {
        String text=folder.getText()==null ? "" : folder.getText().strip();
        if (text.length()>1 && text.startsWith("\"") && text.endsWith("\"")) text=text.substring(1,text.length()-1).strip();
        return text;
    }

    boolean looking() { return looking!=null; }

    private void save() {
        if (looking!=null) return;
        if (GITHUB.equals(source.getValue())) { finish(""); return; }
        String path=path();
        if (path.length()>UpdateSettings.MAX_FOLDER || !UpdateSettings.isFolderPath(path)) {
            Ui.markInvalid(folder,true);
            note("Enter the full path of a folder, on a drive or on a network.",true);
            return;
        }
        Updates.Cancel attempt=new Updates.Cancel();
        looking=attempt;
        for (Control control:java.util.List.of(source,save)) control.setDisable(true);
        chosen();
        note("Looking in the folder...",false);
        CompletableFuture.supplyAsync(() -> {
            try { return service.releases(path,attempt); }
            catch (IOException e) { throw new java.io.UncheckedIOException(e); }
        }).whenComplete((count,error) -> Ui.runLater(() -> {
            if (looking!=attempt) return;
            looking=null;
            for (Control control:java.util.List.of(source,save)) control.setDisable(false);
            chosen();
            if (error==null) { finish(path); return; }
            Throwable cause=error.getCause()!=null ? error.getCause() : error;
            if (cause instanceof java.io.UncheckedIOException wrapped && wrapped.getCause()!=null) cause=wrapped.getCause();
            fish.Log.info(UpdateSourceDialog.class,"An update folder was not accepted: "+fish.Log.reason(cause));
            Ui.markInvalid(folder,true);
            note((cause instanceof Updates.Problem problem ? problem.headline() : "Fish could not read that folder.")
                    +" The update source was not changed.",true);
        }));
    }

    private void finish(String value) {
        stage.close();
        accept.accept(value);
    }

    private void dismiss() {
        if (looking!=null) { looking.cancel(); looking=null; }
        stage.close();
    }
}
