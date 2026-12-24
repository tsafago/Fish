package fish.ui;

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import javafx.collections.FXCollections;
import javafx.embed.swing.SwingFXUtils;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.image.ImageView;
import javafx.scene.layout.*;
import javafx.stage.Stage;
import fish.model.ColorRole;
import fish.print.PrintLayout;
import fish.print.PrintOptions;
import fish.print.ScreenDocument;
import fish.print.ScreenSnapshot;
import fish.print.Spooler;

/**
 * Print options for one pane or for all of them. The preview is the page that will be sent, made from the screens
 * as they were when this opened. Nothing reaches a printer before Print is chosen.
 */
final class PrintDialog {
    private static final String ACTIVE="Active pane";
    private static final double PREVIEW_WIDTH=272,PREVIEW_HEIGHT=352;
    /** The last choices made, for as long as Fish stays open. A new start begins with the plain defaults. */
    private static PrintOptions remembered=PrintOptions.defaults();
    private static String rememberedPrinter;
    static void forget() { remembered=PrintOptions.defaults(); rememberedPrinter=null; }

    final Stage stage;
    final ComboBox<String> printer=new ComboBox<>(),scope=new ComboBox<>();
    final ComboBox<PrintOptions.Arrangement> arrangement=new ComboBox<>(FXCollections.observableArrayList(PrintOptions.Arrangement.values()));
    final CheckBox landscape=new CheckBox("Landscape orientation"),center=new CheckBox("Center on the page"),
            monochrome=new CheckBox("Monochrome (black on white)");
    final Button printButton,cancelButton,previous,next;
    final Label status=new Label(" "),pageLabel=new Label();
    private final ImageView preview=new ImageView();
    private final StackPane sheetFace=new StackPane(preview);
    private final Workspace workspace;
    private final Spooler spooler;
    private final ScreenSnapshot mine;
    private final List<ScreenSnapshot> everyone;
    private final String all;
    private final Map<String,PrintLayout.Sheet> sheets=new HashMap<>();
    private final Set<String> asked=new HashSet<>();
    private PrintOptions.Arrangement arrangementChoice=remembered.arrangement();
    private List<String> printers=List.of();
    private ScreenDocument document;
    private int page,pages;
    private boolean busy,settling,ready;

    /** Null, with a word in the pane's status line, when there is no host screen to print. */
    static PrintDialog open(Workspace workspace,SessionPane pane,boolean all,Spooler spooler) {
        ScreenSnapshot mine=pane.view().printSnapshot();
        List<ScreenSnapshot> everyone=workspace.sessionPanes().stream().map(each -> each.view().printSnapshot()).filter(Objects::nonNull).toList();
        if (everyone.isEmpty() || (!all && mine==null)) {
            pane.problem("No host screen to print.");
            return null;
        }
        PrintDialog dialog=new PrintDialog(workspace,mine,everyone,all,spooler);
        if (workspace.isShowing()) dialog.stage.show();
        return dialog;
    }

    private PrintDialog(Workspace workspace,ScreenSnapshot mine,List<ScreenSnapshot> everyone,boolean wantAll,Spooler spooler) {
        this.workspace=workspace; this.spooler=spooler; this.mine=mine; this.everyone=everyone;
        all="All panes ("+everyone.size()+")";
        stage=Ui.dialogStage(workspace.stage(),"Print",true);

        printer.setPromptText("Looking for printers...");
        printer.setDisable(true);
        if (mine!=null) scope.getItems().add(ACTIVE);
        if (everyone.size()>1 || mine==null) scope.getItems().add(all);
        scope.setValue(wantAll && scope.getItems().contains(all) ? all : scope.getItems().getFirst());
        scope.setDisable(scope.getItems().size()<2);
        landscape.setSelected(remembered.landscape());
        center.setSelected(remembered.center());
        monochrome.setSelected(remembered.monochrome());
        Tooltip.install(arrangement,new Tooltip("How panes share paper when more than one is printed."));
        landscape.setTooltip(new Tooltip("Turn the page on its side. Wide 132-column screens print larger this way."));
        center.setTooltip(new Tooltip("Put the screen in the middle of the page instead of at its top left."));
        monochrome.setTooltip(new Tooltip("Black text. Turn off to print each pane's terminal colors, darkened where they would be hard to read. The page is white either way."));
        for (ComboBox<?> choice:List.of(printer,scope,arrangement)) choice.setMaxWidth(Double.MAX_VALUE);

        VBox options=new VBox(SettingRows.row("Printer",printer),SettingRows.row("Print",scope),SettingRows.row("Arrangement",arrangement),
                SettingRows.toggle(landscape),SettingRows.toggle(center),SettingRows.toggle(monochrome));
        options.setMinWidth(0);
        HBox.setHgrow(options,Priority.ALWAYS);

        sheetFace.getStyleClass().add("fish-print-page");
        sheetFace.setMaxSize(Region.USE_PREF_SIZE,Region.USE_PREF_SIZE);
        preview.setPreserveRatio(true);
        preview.setSmooth(true);
        StackPane frame=new StackPane(sheetFace);
        frame.getStyleClass().add("fish-print-preview");
        frame.setMinSize(PREVIEW_WIDTH+28,PREVIEW_HEIGHT+28);
        frame.setAccessibleText("Preview of the printed page");
        previous=Ui.iconButton("Previous page","back",ColorRole.TEXT,() -> turn(-1));
        next=Ui.iconButton("Next page","right",ColorRole.TEXT,() -> turn(1));
        Ui.role(pageLabel,"muted");
        pageLabel.setMinWidth(96);
        pageLabel.setAlignment(Pos.CENTER);
        HBox pager=new HBox(6,previous,pageLabel,next);
        pager.setAlignment(Pos.CENTER);
        VBox side=new VBox(8,frame,pager);

        HBox body=new HBox(20,options,side);

        status.setWrapText(true);
        status.setMinHeight(34);
        status.getStyleClass().add("fish-setting-note");
        status.setAccessibleText("Printing status");
        HBox.setHgrow(status,Priority.ALWAYS);
        status.setMaxWidth(Double.MAX_VALUE);
        cancelButton=Ui.button("Cancel",this::dismiss);
        printButton=Ui.button("Print",this::send);
        printButton.setDefaultButton(true);
        printButton.setDisable(true);
        HBox actions=new HBox(8,status,cancelButton,printButton);
        actions.setAlignment(Pos.CENTER_RIGHT);

        BorderPane wrapper=new BorderPane();
        wrapper.getStyleClass().addAll("fish-settings","fish-print");
        wrapper.setPadding(new Insets(4,16,16,16));
        wrapper.setCenter(body);
        wrapper.setBottom(actions);
        BorderPane.setMargin(actions,new Insets(12,0,0,0));
        Ui.decorateDialog(stage,wrapper,this::dismiss,840,492);
        stage.setMinWidth(720);
        stage.setMinHeight(516);

        scope.valueProperty().addListener((o,a,b) -> changed());
        printer.valueProperty().addListener((o,a,b) -> changed());
        arrangement.valueProperty().addListener((o,a,value) -> {
            if (!settling && value!=null && !arrangement.isDisabled()) arrangementChoice=value;
            changed();
        });
        for (CheckBox choice:List.of(landscape,center,monochrome)) choice.selectedProperty().addListener((o,a,b) -> changed());
        stage.setOnShown(e -> printButton.requestFocus());
        changed();
        note("Looking for printers...",false);
        CompletableFuture.supplyAsync(() -> {
            try { return new Found(spooler.printers(),spooler.preferred(),null); }
            catch (IOException | RuntimeException e) { return new Found(List.of(),null,fish.Log.reason(e)); }
        }).thenAccept(found -> Ui.runLater(() -> found(found)));
    }

    private record Found(List<String> printers,String preferred,String problem) {}

    private void found(Found found) {
        printers=List.copyOf(found.printers());
        ready=true;
        if (printers.isEmpty()) {
            printer.setPromptText("No printer");
            note(found.problem()!=null ? "Windows could not list its printers: "+found.problem()+"."
                    : "No printer is set up in Windows. Add one in Windows Settings, then choose Print again.",true);
            changed();
            return;
        }
        printer.getItems().setAll(printers);
        // The last printer used, else the one Windows prefers, else the first; a name may be absent, and none is null-safe to look up.
        printer.setValue(listed(rememberedPrinter) ? rememberedPrinter : listed(found.preferred()) ? found.preferred() : printers.getFirst());
        note(" ",false);
        changed();
        if (stage.isShowing()) printButton.requestFocus();
    }

    private boolean listed(String name) { return name!=null && printers.contains(name); }

    private void note(String text,boolean problem) {
        status.setText(text);
        status.setTooltip(text.isBlank() ? null : new Tooltip(text));
        Ui.role(status,problem ? "error" : "muted");
    }

    List<ScreenSnapshot> shots() { return all.equals(scope.getValue()) ? everyone : List.of(mine); }

    /** What the controls say now. One pane is always a page of its own, whatever arrangement is remembered. */
    PrintOptions options() {
        return new PrintOptions(monochrome.isSelected(),landscape.isSelected(),center.isSelected(),
                shots().size()>1 ? arrangementChoice : PrintOptions.Arrangement.ONE_PER_PAGE);
    }

    private PrintLayout.Sheet sheet() {
        PrintLayout.Sheet known=sheets.get(printer.getValue()+"\n"+landscape.isSelected());
        return known!=null ? known : PrintLayout.Sheet.letter(landscape.isSelected());
    }

    /** Asks the chosen printer, once, what paper it holds; until it answers the preview assumes Letter. */
    private void askForSheet() {
        String name=printer.getValue();
        boolean turned=landscape.isSelected();
        String key=name+"\n"+turned;
        if (!listed(name) || !asked.add(key)) return;
        CompletableFuture.supplyAsync(() -> {
            try { return spooler.sheet(name,turned); }
            catch (IOException | RuntimeException e) {
                fish.Log.detail(PrintDialog.class,"A printer did not report its paper: "+fish.Log.reason(e));
                return null;
            }
        }).thenAccept(sheet -> Ui.runLater(() -> {
            if (sheet!=null) { sheets.put(key,sheet); changed(); }
        }));
    }

    private void changed() {
        if (settling) return;
        settling=true;
        try {
            boolean several=shots().size()>1;
            arrangement.setDisable(busy || !several);
            arrangement.setValue(several ? arrangementChoice : PrintOptions.Arrangement.ONE_PER_PAGE);
        } finally { settling=false; }
        askForSheet();
        document=new ScreenDocument(shots(),options());
        pages=document.pages(sheet());
        page=Math.max(0,Math.min(page,pages-1));
        show();
        printer.setDisable(busy || printers.isEmpty());
        printButton.setDisable(busy || !ready || printer.getValue()==null || pages<1);
    }

    private void turn(int by) {
        page=Math.max(0,Math.min(pages-1,page+by));
        show();
    }

    private void show() {
        PrintLayout.Sheet sheet=sheet();
        double fit=Math.min(PREVIEW_WIDTH/sheet.paperWidth(),PREVIEW_HEIGHT/sheet.paperHeight());
        // Twice the pixels of its size on screen, so small text stays legible on dense displays.
        preview.setImage(SwingFXUtils.toFXImage(document.image(sheet,page,fit*2),null));
        preview.setFitWidth(sheet.paperWidth()*fit);
        preview.setFitHeight(sheet.paperHeight()*fit);
        sheetFace.setPrefSize(sheet.paperWidth()*fit,sheet.paperHeight()*fit);
        pageLabel.setText(pages==1 ? "1 page" : "Page "+(page+1)+" of "+pages);
        for (Node turn:List.of(previous,next)) SettingRows.shown(turn,pages>1);
        previous.setDisable(page==0);
        next.setDisable(page>=pages-1);
    }

    int pages() { return pages; }
    ScreenDocument document() { return document; }
    boolean sending() { return busy; }

    private void busy(boolean value) {
        busy=value;
        for (Node control:List.of(scope,landscape,center,monochrome,cancelButton)) control.setDisable(value);
        scope.setDisable(value || scope.getItems().size()<2);
        changed();
    }

    private void send() {
        if (busy || printButton.isDisabled()) return;
        String target=printer.getValue();
        ScreenDocument job=document;
        PrintOptions chosen=options();
        int panes=job.shots().size();
        String name=panes==1 ? "Fish - "+job.shots().getFirst().name() : "Fish - "+panes+" panes";
        busy(true);
        note("Sending to "+target+"...",false);
        CompletableFuture.supplyAsync(() -> {
            try { return spooler.print(target,name,chosen.landscape(),job); }
            catch (IOException e) { throw new java.io.UncheckedIOException(e); }
        }).whenComplete((sent,error) -> Ui.runLater(() -> {
            if (error!=null) {
                Throwable cause=error.getCause()!=null ? error.getCause() : error;
                if (cause instanceof java.io.UncheckedIOException wrapped && wrapped.getCause()!=null) cause=wrapped.getCause();
                busy(false);
                if (cause instanceof Spooler.Cancelled) {
                    fish.Log.info(PrintDialog.class,"Print cancelled before anything was sent");
                    note("Printing was cancelled. Nothing was sent.",false);
                } else {
                    fish.Log.warn(PrintDialog.class,"Print failed on "+target+": "+fish.Log.reason(cause));
                    String reason=cause.getMessage()==null || cause.getMessage().isBlank() ? "the printer did not accept the job" : cause.getMessage();
                    note("Not printed: "+reason+".",true);
                }
                return;
            }
            remembered=new PrintOptions(chosen.monochrome(),chosen.landscape(),chosen.center(),arrangementChoice);
            rememberedPrinter=target;
            // What was printed is never logged, only that it was.
            fish.Log.info(PrintDialog.class,"Printed "+panes+(panes==1 ? " pane" : " panes")+" on "+sent+(sent==1 ? " page" : " pages")
                    +" ("+chosen.arrangement()+", "+(chosen.monochrome() ? "monochrome" : "color")+", "
                    +(chosen.landscape() ? "landscape" : "portrait")+") to "+target);
            busy=false;
            stage.close();
            SessionPane active=workspace.active();
            if (active!=null) {
                active.toast("Sent "+sent+(sent==1 ? " page" : " pages")+" to "+target+".");
                active.focusTerminal();
            }
        }));
    }

    private void dismiss() {
        if (busy) return;
        stage.close();
        if (workspace.active()!=null) workspace.active().focusTerminal();
    }
}
