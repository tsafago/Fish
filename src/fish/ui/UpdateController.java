package fish.ui;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;
import fish.Main;
import fish.model.UpdateSettings;
import fish.update.Updates;

public final class UpdateController implements AutoCloseable {
    private final Workspace workspace;
    private final Updates service;
    private final BiPredicate<Window,String> confirm;
    private final TransientNotice notice;
    private final Timeline startupTimer;
    private Updates.Cancel startupCancel;
    private Updates.Release startupOffer;
    private static final Updates.Version INSTALLED=Updates.Version.parse(Main.VERSION);
    private Updates.Release offered;
    private Stage dialog;
    private Updates.Cancel dialogCancel;
    private Updates.Download download;
    private boolean closed;
    private volatile boolean handedOff;
    private Runnable checkAction=() -> {};
    private boolean checked;
    private boolean busy;
    private Button updateButton;
    private BooleanSupplier dirty=() -> false;
    private Supplier<UpdateSettings.Channel> channel;
    private UpdateSettings.Channel offeredChannel;
    /** The update folder the open Settings window would check, empty for GitHub, and the one the offer came from. */
    private Supplier<String> folder=() -> "";
    private String offeredFolder;
    private Label sourceNote;
    private Runnable forget=() -> {};

    UpdateController(Workspace workspace) { this(workspace,new Updates()); }
    UpdateController(Workspace workspace,Updates service) {
        this(workspace,service,(owner,message) -> Ui.confirm(owner,message,"Update Fish"));
    }
    UpdateController(Workspace workspace,Updates service,BiPredicate<Window,String> confirm) {
        this.workspace=workspace; this.service=service;
        this.confirm=confirm;
        notice=new TransientNotice(() -> { if (workspace.active()!=null) workspace.active().focusTerminal(); });
        notice.action("Update...",this::manual);
        notice.action("Hide version",() -> {
            if (startupOffer!=null)
                workspace.updateSettings(workspace.updateSettings().ignore(startupOffer.version().toString()));
        });
        startupTimer=new Timeline(new KeyFrame(Duration.millis(2400),e -> checkStartup()));
    }

    public TransientNotice noticeBanner() { return notice; }
    Updates service() { return service; }

    void startup() { if (!closed) startupTimer.playFromStart(); }

    public void checkStartup() {
        UpdateSettings policy=workspace.updateSettings();
        if (closed || workspace.closing() || !policy.startup()) return;
        cancelStartupCheck();
        startupCancel=new Updates.Cancel(); Updates.Cancel cancel=startupCancel;
        CompletableFuture.supplyAsync(() -> {
            try { return service.check(Main.VERSION,policy.channel(),policy.startupPatches(),policy.folder(),cancel); }
            catch (IOException e) { throw new java.io.UncheckedIOException(e); }
        }).whenComplete((result,err) -> Ui.runLater(() -> {
            if (startupCancel!=cancel) return;
            startupCancel=null;
            UpdateSettings current=workspace.updateSettings();
            if (closed || workspace.closing() || dialog!=null || !current.startup()) return;
            if (err!=null) {
                // Without a connection this is the ordinary case, so it is logged and nothing is shown.
                Throwable cause=err.getCause()!=null ? err.getCause() : err;
                if (cause instanceof java.io.UncheckedIOException uio && uio.getCause()!=null) cause=uio.getCause();
                fish.Log.detail(UpdateController.class,"Startup update check did not finish: "+fish.Log.reason(cause));
                return;
            }
            fish.Log.detail(UpdateController.class,"Startup update check on the "+policy.channel()+" channel: "
                    +result.map(found -> "Fish "+found.version()+" is available").orElse("nothing newer"));
            if (result.isPresent() && allowsStartupOffer(result.get(),current)) {
                startupOffer=result.get();
                notice.setErrorStyle(false);
                notice.showMessage("Fish "+startupOffer.version()+" is available",false);
                workspace.layoutOverlays();
            }
        }));
    }

    void settingsChanged(UpdateSettings previous,UpdateSettings current) {
        boolean moved=!previous.folder().equals(current.folder());
        if (moved) {
            // Whatever was found came from the other place.
            fish.Log.info(UpdateController.class,current.folder().isEmpty() ? "Updates now come from GitHub releases"
                    : "Updates now come only from the update folder "+current.folder());
            forget.run();
        }
        if (startupOffer!=null && (moved || !allowsStartupOffer(startupOffer,current))) dismissStartupOffer();
        if (startupCancel!=null && (moved || !current.startup() || previous.channel()!=current.channel()
                || previous.startupPatches()!=current.startupPatches())) {
            cancelStartupCheck();
            if (current.startup()) checkStartup();
        }
        refreshAvailability();
    }

    private static boolean allowsStartupOffer(Updates.Release release,UpdateSettings policy) {
        return policy.startup() && (policy.startupPatches() || !release.version().sameReleaseLine(INSTALLED))
                && (!release.preview() || policy.channel()==UpdateSettings.Channel.PREVIEW_PATCHES)
                && !release.version().toString().equals(policy.ignoredVersion());
    }

    private void dismissStartupOffer() {
        startupOffer=null;
        notice.dismiss();
    }

    private void cancelStartupCheck() {
        if (startupCancel!=null) startupCancel.cancel();
        startupCancel=null;
    }

    void settings() { workspace.preferences("Check for updates"); }

    public void manual() {
        if (closed || workspace.closing()) return;
        workspace.preferences("Check for updates");
        ensureCheck();
    }

    void ensureCheck() {
        if (!checked && dialog!=null) {
            checked=true; checkAction.run();
        }
    }

    void refreshAvailability() {
        if (updateButton==null) return;
        String place=folder.get();
        boolean current=offered!=null && offeredChannel==channel.get() && place.equals(offeredFolder);
        updateButton.setDisable(!current || busy || dirty.getAsBoolean() || workspace.closing());
        updateButton.setTooltip(dirty.getAsBoolean() ? new Tooltip("Wait for settings to save, or repair the marked edits before updating.")
                : !current ? new Tooltip("Check for updates in the selected channel first.") : null);
        // Said only when it is not the usual place, so nobody is left wondering why GitHub's releases are not offered.
        sourceNote.setText(place.isEmpty() ? "" : "Updates come only from the folder "+place+", not from GitHub.");
        SettingRows.shown(sourceNote,!place.isEmpty());
    }

    void detach(Stage window) {
        if (dialog!=window) return;
        if (dialogCancel!=null) dialogCancel.cancel();
        if (download!=null && !handedOff) { cleanup(download); download=null; }
        dialog=null; updateButton=null; sourceNote=null; forget=() -> {}; checked=false; busy=false;
    }

    /**
     * @param folder       the update folder the window would check now, empty for GitHub
     * @param chooseSource opens the choice of update source; it is what holding Check for updates down does
     */
    BorderPane panel(Stage window,BooleanSupplier dirty,Supplier<UpdateSettings.Channel> channel,Supplier<String> folder,Runnable chooseSource) {
        if (dialog!=null) detach(dialog);
        this.dirty=dirty; this.channel=channel; this.folder=folder; dialog=window; checked=false;
        Label status=new Label("Fish "+Main.VERSION);
        status.setWrapText(true);
        MarkdownView notes=new MarkdownView("Fish release notes");
        notes.setVisible(false);
        notes.managedProperty().bind(notes.visibleProperty());

        ProgressBar progress=new ProgressBar(0);
        progress.setMaxWidth(Double.MAX_VALUE);
        progress.setVisible(false);
        progress.setManaged(false);

        Button update=Ui.button("Update...",() -> {});
        update.setDisable(true);
        update.setVisible(false); update.managedProperty().bind(update.visibleProperty());
        updateButton=update;

        Button retry=Ui.button("Check for updates",() -> {});
        PressAndHold.on(retry,PressAndHold.HOLD,chooseSource);
        Label source=SettingRows.note("");
        sourceNote=source;
        Button close=Ui.button("Cancel download",() -> {});
        close.setOnAction(e -> {
            if (workspace.closing() && !closed) return;
            if (dialogCancel!=null) dialogCancel.cancel();
            dialogCancel=null; busy=false;
            if (download!=null && !handedOff) { cleanup(download); download=null; }
            progress.setVisible(false); progress.setManaged(false);
            close.setVisible(false);
            status.setText("Download canceled. Check again to retry.");
            retry.setDisable(false); refreshAvailability();
        });
        close.setVisible(false); close.managedProperty().bind(close.visibleProperty());

        HBox operations=new HBox(8,retry,update,close); operations.setAlignment(Pos.CENTER_RIGHT);
        operations.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        VBox top=new VBox(SettingRows.row(status,operations),source,progress);
        forget=() -> {
            if (busy) return;
            offered=null; offeredChannel=null; offeredFolder=null;
            status.setText("Fish "+Main.VERSION);
            notes.setVisible(false); update.setVisible(false);
        };

        BorderPane body=new BorderPane();
        body.setTop(top);
        BorderPane.setMargin(top,new javafx.geometry.Insets(0,0,12,0));
        body.setCenter(notes);

        Runnable check=() -> {
            cancelStartupCheck();
            dismissStartupOffer();
            if (download!=null && !handedOff) { cleanup(download); download=null; }
            if (dialogCancel!=null) dialogCancel.cancel();
            Updates.Cancel cancel=new Updates.Cancel(); dialogCancel=cancel;
            UpdateSettings.Channel requestedChannel=channel.get(); offeredChannel=null;
            String requestedFolder=folder.get(); offeredFolder=null;
            busy=true;
            status.setText("Checking for updates...");
            update.setDisable(true); update.setVisible(false); retry.setDisable(true); notes.setVisible(false);
            progress.setVisible(false); progress.setManaged(false); progress.setProgress(0);
            close.setVisible(false);
            CompletableFuture.supplyAsync(() -> {
                try { return service.check(Main.VERSION,requestedChannel,true,requestedFolder,cancel); }
                catch (IOException e) { throw new java.io.UncheckedIOException(e); }
            }).whenComplete((found,err) -> Ui.runLater(() -> {
                if (closed || dialog!=window || dialogCancel!=cancel) return;
                busy=false;
                retry.setDisable(false);
                if (err!=null) {
                    Throwable cause=err.getCause()!=null ? err.getCause() : err;
                    if (cause instanceof java.io.UncheckedIOException uio && uio.getCause()!=null) cause=uio.getCause();
                    // Each way of not reaching a release says so; none of them reads as "up to date".
                    status.setText(cause instanceof Updates.Problem problem ? problem.headline() : "Update check failed. Check again to retry.");
                    fish.Log.info(UpdateController.class,"Update check failed: "+fish.Log.reason(cause));
                    notes.setVisible(true);
                    notes.markdown(cause.getMessage()==null ? cause.toString() : cause.getMessage());
                    return;
                }
                offered=found.orElse(null);
                offeredChannel=requestedChannel;
                offeredFolder=requestedFolder;
                fish.Log.info(UpdateController.class,"Update check "+(requestedFolder.isEmpty() ? "on GitHub" : "in the update folder")+", "+requestedChannel+" channel: "
                        +found.map(release -> "Fish "+release.version()+" is available").orElse("nothing newer than "+Main.VERSION));
                status.setText(found.isEmpty() ? "Fish "+Main.VERSION+" is up to date."
                        : "Fish "+offered.version()+(offered.preview() ? " beta" : "")+" is available.");
                if (found.isPresent()) notes.markdown(offered.notes().isBlank() ? "No patch notes for this version." : offered.notes());
                notes.setVisible(found.isPresent()); update.setVisible(found.isPresent());
                refreshAvailability();
            }));
        };
        checkAction=check;
        retry.setOnAction(e -> check.run());
        update.setOnAction(e -> {
            Updates.Release release=offered;
            if (release==null || busy || dirty.getAsBoolean() || offeredChannel!=channel.get() || !folder.get().equals(offeredFolder)
                    || !confirm.test(window,"Install Fish "+release.version()+" for this account? All sessions will close. Fish will reopen after the update.")) return;
            Updates.Cancel cancel=new Updates.Cancel(); dialogCancel=cancel;
            busy=true;
            update.setDisable(true); retry.setDisable(true);
            progress.setVisible(true); progress.setManaged(true);
            close.setVisible(true); close.setDisable(false);
            status.setText(release.fromFolder() ? "Copying Fish "+release.version()+" from the update folder and verifying it..."
                    : "Downloading and verifying Fish "+release.version()+"...");
            CompletableFuture.supplyAsync(() -> {
                try {
                    return service.download(release,cancel,count -> Ui.runLater(() -> {
                        if (dialog==window && dialogCancel==cancel)
                            progress.setProgress(Math.min(1.0,(double)count/release.installer().size()));
                    }));
                } catch (IOException ex) { throw new java.io.UncheckedIOException(ex); }
            }).whenComplete((result,err) -> Ui.runLater(() -> {
                if (err!=null) {
                    if (dialog==window && dialogCancel==cancel) {
                        Throwable cause=err.getCause()!=null ? err.getCause() : err;
                        if (cause instanceof java.io.UncheckedIOException uio && uio.getCause()!=null) cause=uio.getCause();
                        busy=false;
                        fish.Log.warn(UpdateController.class,"Update was not installed: "+fish.Log.reason(cause));
                        status.setText(cause instanceof Updates.Problem problem ? problem.headline() : "Update not installed.");
                        notes.markdown(cause.getMessage()==null ? cause.toString() : cause.getMessage());
                        retry.setDisable(false);
                        progress.setVisible(false); progress.setManaged(false);
                        close.setVisible(false); refreshAvailability();
                    }
                    return;
                }
                if (closed || dialog!=window || dialogCancel!=cancel) { cleanup(result); return; }
                download=result;
                status.setText("Verified. Starting setup; all Fish windows close only after setup starts.");
                close.setDisable(true);
                boolean starting=workspace.updateAndExit(() -> {
                    cancel.check();
                    service.launch(result,ProcessHandle.current().pid(),workspace.dataDirectory());
                    handedOff=true;
                },message -> {
                    if (dialog==window) {
                        busy=false;
                        status.setText("Update not started. Fish is still open.");
                        notes.markdown(message);
                        retry.setDisable(false);
                        progress.setVisible(false); progress.setManaged(false);
                        close.setVisible(false); refreshAvailability();
                    }
                });
                if (!starting) {
                    busy=false;
                    status.setText("Update not started. Finish the pending login, then check again.");
                    retry.setDisable(false); close.setVisible(false); refreshAvailability();
                    progress.setVisible(false); progress.setManaged(false);
                }
            }));
        });
        refreshAvailability();
        return body;
    }

    private static void cleanup(Updates.Download value) {
        try { value.close(); }
        catch (IOException e) { fish.Log.warn(UpdateController.class,"Temporary update cleanup failed: "+e.getMessage()); }
    }

    @Override public void close() {
        closed=true; startupTimer.stop(); notice.dispose();
        cancelStartupCheck();
        if (dialogCancel!=null) dialogCancel.cancel();
        if (dialog!=null) dialog.close();
        if (download!=null && !handedOff) cleanup(download);
        service.close();
    }
}
