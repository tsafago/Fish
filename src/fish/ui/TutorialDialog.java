package fish.ui;

import java.util.ArrayList;
import java.util.List;
import javafx.application.Platform;
import javafx.beans.value.ChangeListener;
import javafx.collections.ListChangeListener;
import javafx.geometry.Bounds;
import javafx.geometry.Insets;
import javafx.geometry.Point2D;
import javafx.geometry.Pos;
import javafx.geometry.Rectangle2D;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.control.skin.ComboBoxListViewSkin;
import javafx.scene.input.InputMethodEvent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;
import javafx.stage.Popup;
import javafx.stage.PopupWindow;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.Window;
import fish.model.ColorRole;
import fish.model.StateStore;

/** Pass-through highlights and explicit production-action events; never performs a host or credential operation. */
public final class TutorialDialog {
    public enum Guide {
        GETTING_STARTED("Getting started","Getting started tutorial"),
        NEW_PROFILE("Making a new profile...","Tutorial: New profile"),
        APPEARANCE("Changing how Fish looks...","Tutorial: Appearance"),
        KEYBOARD("Changing keyboard shortcuts...","Tutorial: Keyboard shortcuts"),
        PANES("Arranging session panes...","Tutorial: Pane tips"),
        DESKTOP_SHORTCUTS("Making a desktop shortcut...","Tutorial: Desktop shortcuts");
        public final String title,action;
        Guide(String title,String action) { this.title=title; this.action=action; }
    }

    private record Step(String title,String text,String surface,String control,String event) {}

    private final Workspace workspace;
    private final boolean firstRun;
    private final Guide guide;
    private final List<Step> steps;
    private final Label title=new Label(),progress=new Label();
    private final Label text=new Label();
    private final VBox card=new VBox(8);
    // Used only when a small host cannot fit the card beside the target.
    private final Popup overflow=new Popup();
    private final Button next,close;
    private final Rectangle highlightRect=new Rectangle();
    private final Pane highlightLayer=new Pane(highlightRect);
    private final ChangeListener<Number> geometryListener=(obs,oldV,newV) -> syncHighlightAndPosition();
    private final ChangeListener<Object> anchorBoundsListener=(obs,oldV,newV) -> syncHighlightAndPosition();
    private ProfilesEditor editor;
    private int step;
    private boolean ended,refreshing;
    private Node anchor,observedAnchor;
    private Pane observedRoot;
    private Window targetWindow;
    private Pane cardRoot;
    private boolean queued;
    private final ChangeListener<Boolean> focusChanged=(o,old,focused) -> queueRefresh();
    private final ListChangeListener<Window> windowsChanged=change -> {
        while (change.next()) {
            for (Window w:change.getAddedSubList()) if (w!=overflow && related(w)) {
                if (w instanceof Stage) w.focusedProperty().addListener(focusChanged);
                queueRefresh();
            }
            for (Window w:change.getRemoved()) if (w!=overflow && (w==targetWindow || related(w))) {
                if (w instanceof Stage) w.focusedProperty().removeListener(focusChanged);
                queueRefresh();
            }
        }
    };

    public TutorialDialog(Workspace workspace,boolean firstRun) { this(workspace,Guide.GETTING_STARTED,firstRun); }

    public TutorialDialog(Workspace workspace,Guide guide,boolean firstRun) {
        this.workspace=workspace;
        this.firstRun=firstRun;
        this.guide=guide;
        this.steps=steps(guide);
        if (firstRun) workspace.tutorialStatus(StateStore.Tutorial.IN_PROGRESS);

        highlightLayer.setMouseTransparent(true);
        highlightLayer.setManaged(false);
        highlightLayer.setViewOrder(-100.0);
        highlightRect.setMouseTransparent(true);
        highlightRect.setStrokeWidth(2.0);
        highlightRect.setArcWidth(8);
        highlightRect.setArcHeight(8);

        title.getStyleClass().add("fish-section-title");
        title.setWrapText(true);
        title.setMinWidth(0);
        Ui.role(progress,"muted");
        BorderPane heading=new BorderPane();
        heading.setCenter(title);
        BorderPane.setAlignment(title,Pos.CENTER_LEFT);

        text.setWrapText(true);
        text.setMaxWidth(Double.MAX_VALUE);

        next=Ui.button("Next",this::advance);
        HBox navigation=new HBox(next);
        navigation.setAlignment(Pos.CENTER_RIGHT);

        close=Ui.iconButton("End tutorial","close",ColorRole.TEXT,() -> finish(false));
        close.setFocusTraversable(true);
        HBox meta=new HBox(8,progress,close);
        meta.setAlignment(Pos.CENTER_RIGHT);
        heading.setRight(meta);
        card.setAccessibleText(guide.title+" tutorial");
        card.setPadding(new Insets(10,12,12,12));
        card.getStyleClass().add("fish-tutorial-guide");
        card.getChildren().setAll(heading,text,navigation);
        card.setManaged(false);
        card.setViewOrder(-101);
        card.addEventFilter(KeyEvent.KEY_PRESSED,e -> {
            if (e.getCode()==KeyCode.ESCAPE) { e.consume(); finish(false); }
        });
        overflow.setAutoHide(false);
        overflow.setHideOnEscape(false);
        overflow.setAutoFix(false);
        // PopupWindow normally forwards its owner's keystrokes to the popup
        // first. The overflow view is mouse-operated; keys still belong to
        // the open menu, combo or form, including Escape and IME composition.
        var dispatch=overflow.getScene().getEventDispatcher();
        overflow.getScene().setEventDispatcher((e,tail) -> e instanceof KeyEvent || e instanceof InputMethodEvent
                ? e : dispatch.dispatchEvent(e,tail));
        Window.getWindows().addListener(windowsChanged);
        for (Window w:Window.getWindows()) if (w instanceof Stage && related(w)) w.focusedProperty().addListener(focusChanged);
        go(0);
    }

    public Stage hostStage() { return cardRoot!=null && cardRoot.getScene().getWindow() instanceof Stage s ? s : workspace.stage(); }
    public Pane card() { return card; }
    static boolean insideCard(Object target) {
        for (Node n=target instanceof Node node ? node : null;n!=null;n=n.getParent())
            if (n.getStyleClass().contains("fish-tutorial-guide")) return true;
        return false;
    }
    public int currentStep() { return step; }
    public Guide guide() { return guide; }
    public Button closeButton() { return close; }
    public Button nextButton() { return next; }
    public Window targetWindow() { return targetWindow; }
    public Node currentAnchor() { return anchor; }
    public Pane highlightLayer() { return highlightLayer; }
    public Rectangle highlightRect() { return highlightRect; }

    private void queueRefresh() {
        if (!queued && !ended) {
            queued=true;
            Platform.runLater(() -> { queued=false; refreshTarget(); });
        }
    }

    public boolean related(Window window) {
        for (Window cur=window;cur!=null;cur=cur instanceof Stage s ? s.getOwner() :
                cur instanceof PopupWindow p ? p.getOwnerWindow() : null) {
            if (cur==workspace.stage()) return true;
        }
        return false;
    }

    public void go(int value) {
        if (ended) return;
        step=Math.max(0,Math.min(steps.size()-1,value));
        refreshTarget();
    }

    private void advance() {
        if (step==steps.size()-1) finish(true);
        else go(step+1);
    }

    public void action(String event) {
        if (!ended) {
            if (step<steps.size()-1 && steps.get(step).event().equals(event)) advance();
            else refreshTarget();
        }
    }

    private static Step s(String title,String text,String surface,String control,String event) {
        return new Step(title,text,surface,control,event);
    }

    private static List<Step> steps(Guide guide) {
        return switch (guide) {
            case GETTING_STARTED -> List.of(
                    s("Choose a profile","Pick a workstation profile in the top-bar selector beside +. Create or edit profiles in Edit > Settings > Profiles.","add-profile","","add-profile-selected"),
                    s("Open a session pane","Click + to connect the selected profile in a new pane (reusing an unused starter pane first).","add","","Add pane"),
                    s("Close a pane","Click the X in the pane's top-right corner. Closing the last connected pane keeps it open offline.","close","","Close pane"),
                    s("Customize Fish","Open Edit > Settings to adjust themes, terminal colors, fonts, profiles, and shortcuts.","settings","","settings-Appearance"),
                    s("More guides","Open Help > Tutorials anytime for focused guides on profiles, shortcuts, pane layouts, and .lnk launchers.","Help","Tutorials",""));
            case APPEARANCE -> List.of(
                    s("Open Appearance","Open Edit > Settings and select Appearance on the left.","Appearance","theme","settings-Appearance"),
                    s("App theme","Keep System to follow Windows, or choose a theme for every Fish window.","Appearance","theme","appearance-theme"),
                    s("Default terminal color","Choose the color profiles use by default. Choose Custom color to pick your own, or set a different color for one profile in Profiles.","Appearance","palette","appearance-palette"),
                    s("Terminal font","Choose a Fixed-width font or browse to a local .ttf/.otf file and click Check font.","Appearance","font","appearance-font"),
                    s("Pane header","Toggle Show pane header and choose which details appear above each pane.","Appearance","header","appearance-header"),
                    s("Pane footer","Toggle Show pane footer and choose which details appear below each pane.","Appearance","footer","appearance-footer"),
                    s("Auto-save status","Valid changes apply right away and persist automatically when the footer shows Saved.","Appearance","apply","settings-applied"));
            case NEW_PROFILE -> List.of(
                    s("Open Profiles","Open Edit > Settings > Profiles to create or edit workstation profiles.","Profiles","list","settings-Profiles"),
                    s("Create a profile","Click New profile. Profile changes save automatically.","Profiles","new","profile-new"),
                    s("Name your profile and enter the host","Enter an IBM i hostname or IP address and a name you will recognize.","Profiles","host","profile-address"),
                    s("Choose how to sign in","Choose the sign-in method your workplace uses, then enter any details it requires. Click Next when ready.","Profiles","authentication",""),
                    s("Set a device name (optional)","Enter a device name if your workstation requires one. Otherwise, click Next.","Profiles","device","profile-device"),
                    s("Connect from the toolbar","Pick your new profile beside +. Click + to open a session when you're ready.","add-profile","",""));
            case KEYBOARD -> List.of(
                    s("Open Keyboard Shortcuts","Open Edit > Settings > Keyboard Shortcuts to customize app and 5250 host keys.","Keyboard Shortcuts","keyboard-search","settings-Keyboard Shortcuts"),
                    s("Filter actions","Type an action name or key in the search box to narrow the list.","Keyboard Shortcuts","keyboard-search","keyboard-search"),
                    s("Select an action","Click a row in the table to change the key combinations for that action.","Keyboard Shortcuts","keyboard-table","keyboard-action"),
                    s("Record a key combination","Click Record key combination, press the keys, then click Add. It is assigned and saved at once.","Keyboard Shortcuts","keyboard-keys","keyboard-binding"),
                    s("Auto-save check","A key combination that conflicts with nothing applies at once; the footer confirms Saved.","Keyboard Shortcuts","apply","settings-applied"));
            case PANES -> List.of(
                    s("Add a pane","Pick a profile beside + and click + to open up to eight independent panes.","add","","Add pane"),
                    s("Resize side-by-side","Drag the divider left or right.","divider-horizontal","","divider-horizontal"),
                    s("Move a pane to an edge","Drag a pane header toward a window or pane edge. Drop it when the preview shows the arrangement you want.","drag-pane","","panes-arranged"),
                    s("Resize stacked rows","Drag the horizontal divider vertically to adjust stacked pane heights.","divider-vertical","","divider-vertical"),
                    s("Swap two panes","Drag a pane by its header and drop it in the center of another pane to swap them.","drag-pane","","panes-swapped"),
                    s("Startup behavior","In Edit > Settings > General, choose whether restored panes reconnect automatically on launch.","General","startup","startup-changed"),
                    s("Fit & navigate","Use View > Fit host screen to scale text to the pane, and Ctrl+Tab to cycle panes.","View","Fit host screen","Fit host screen"),
                    s("Create a desktop shortcut","In Settings > Desktop Shortcuts, name your shortcut and click Create desktop shortcut to reopen these panes.","Shortcuts","shortcut-create","shortcut-created"));
            case DESKTOP_SHORTCUTS -> List.of(
                    s("Pick a profile (optional)","For a single-profile launcher, select that profile beside +. To use your current layout, click Next.","add-profile","","add-profile-selected"),
                    s("Set up panes","Click + to open a pane, or click Next if your panes are ready.","add","","Add pane"),
                    s("Open Settings","Open Edit > Settings, then select Shortcuts.","Shortcuts","shortcut-name","settings-Shortcuts"),
                    s("Name your shortcut","Enter a name you will recognize on your Desktop, such as Morning work.","Shortcuts","shortcut-name","shortcut-named"),
                    s("Create your shortcut","To open these panes at Windows sign-in, turn on the switch. Then click Create desktop shortcut.","Shortcuts","shortcut-create","shortcut-created"),
                    s("Open from your Desktop","Double-click the shortcut on your Desktop to open these panes in a new Fish window.","Shortcuts","shortcut-status",""));
        };
    }

    private Node target(Step current) {
        Preferences settings=workspace.tutorialPreferences();
        return switch (current.surface()) {
            case "connect" -> workspace.active().tutorialConnectionTarget();
            case "add" -> workspace.chrome().openTutorialMenuRow("Add pane",workspace.tutorialAddTarget());
            case "add-profile" -> workspace.tutorialProfileTarget();
            case "close" -> workspace.active().tutorialCloseTarget();
            case "drag-pane" -> workspace.active().tutorialDragTarget();
            case "settings" -> workspace.tutorialSettingsTarget();
            case "divider-horizontal","divider-vertical" -> {
                Node divider=workspace.tutorialDivider(current.surface().equals("divider-horizontal"));
                yield divider==null ? workspace.tutorialAddTarget() : divider;
            }
            case "Profiles","Appearance","Keyboard Shortcuts","General","Shortcuts" -> {
                if (current.surface().equals("Profiles") && editor!=null) yield editor.tutorialTarget(current.control());
                if (settings==null) yield workspace.tutorialSettingsTarget();
                yield current.surface().equals(settings.category()) ? settings.tutorialTarget(current.control())
                        : settings.tutorialCategory(current.surface());
            }
            default -> workspace.tutorialMenuTarget(current.surface(),current.control());
        };
    }

    public void refreshTarget() {
        if (ended || refreshing) return;
        refreshing=true;
        try {
            editor=workspace.tutorialProfileEditor();
            Step current=steps.get(step);
            Node target=target(current);
            String message=current.text();
            if (target instanceof ListCell<?> cell && current.surface().equals(cell.getItem()))
                message="Select "+Preferences.categoryLabel(current.surface())+" in the Settings sidebar.";
            if (guide==Guide.APPEARANCE && current.control().equals("palette") && workspace.tutorialPreferences()!=null
                    && workspace.tutorialPreferences().category().equals("Appearance") && workspace.tutorialPreferences().customPalette()) {
                message+=" The custom theme sets terminal colors. Pick a built-in theme to change profile colors, or click Next.";
                target=workspace.tutorialPreferences().tutorialTarget("theme");
            }
            if (current.surface().startsWith("divider-") && workspace.tutorialDivider(current.surface().equals("divider-horizontal"))==null)
                message+=" Click + to add a second pane, or click Next.";
            if (current.surface().equals("add") && workspace.sessionPanes().size()==8)
                message+=" All eight pane slots are full. Close one first, or click Next.";
            if (current.surface().equals("close") && workspace.sessionPanes().size()==1 && !workspace.active().busy())
                message="The X is hidden when only one offline pane is open. Click Next.";

            // If this step leads back to the workspace, don't strand the instructions behind Settings.
            for (Window w:Window.getWindows()) {
                if (!(w instanceof Stage s) || !s.isFocused() || !related(s)
                        || target!=null && target.getScene()==s.getScene()) continue;
                if (s==workspace.stage()) {
                    if (target!=null && target.getScene()!=null && target.getScene().getWindow() instanceof Stage) {
                        target=workspace.tutorialSettingsTarget();
                        message="Open Edit > Settings, then select "+Preferences.categoryLabel(current.surface())+".";
                    }
                } else {
                    target=s.getScene().lookup(".fish-window-close");
                    message="Return to the workspace to continue. "+current.text();
                }
                break;
            }
            if (target instanceof ComboBox<?> combo && combo.isShowing() && combo.getSkin() instanceof ComboBoxListViewSkin<?> skin) {
                Node list=skin.getPopupContent();
                if (list.getScene()!=null && list.getScene().getWindow().isShowing()) target=list;
            }
            title.setText(current.title());
            progress.setText((step+1)+" of "+steps.size());
            if (!text.getText().equals(message)) text.setText(message);
            next.setText(step==steps.size()-1 ? "Finish" : "Next");

            bindAnchorObserver(target);
            anchor=target;
            Scene targetScene=anchor==null ? workspace.scene() : anchor.getScene();
            Window win=targetScene==null ? workspace.stage() : targetScene.getWindow();
            if (win==null) win=workspace.stage();

            if (targetWindow!=win) {
                detachWindowListeners(targetWindow);
                detachHighlight();
                targetWindow=win;
                attachWindowListeners(targetWindow);
            }
            if (targetScene!=null && targetScene.getRoot() instanceof Pane rootPane) {
                attachHighlightRoot(rootPane);
            }
            Window host=targetWindow;
            while (host instanceof PopupWindow popup) host=popup.getOwnerWindow();
            Pane root=host!=null && host.getScene()!=null && host.getScene().getRoot() instanceof Pane p ? p : null;
            if (root!=cardRoot) {
                detachCard();
                cardRoot=root;
                if (root!=null) {
                    root.widthProperty().addListener(geometryListener);
                    root.heightProperty().addListener(geometryListener);
                    root.getChildren().add(card);
                }
            }
            syncHighlightAndPosition();
        } finally {
            refreshing=false;
        }
    }

    private void detachCard() {
        overflow.hide();
        overflow.getContent().clear();
        if (cardRoot==null) return;
        cardRoot.widthProperty().removeListener(geometryListener);
        cardRoot.heightProperty().removeListener(geometryListener);
        cardRoot.getChildren().remove(card);
        cardRoot=null;
    }

    private void bindAnchorObserver(Node nextAnchor) {
        if (observedAnchor==nextAnchor) return;
        if (observedAnchor!=null) {
            observedAnchor.layoutBoundsProperty().removeListener(anchorBoundsListener);
            observedAnchor.localToSceneTransformProperty().removeListener(anchorBoundsListener);
        }
        observedAnchor=nextAnchor;
        if (observedAnchor!=null) {
            observedAnchor.layoutBoundsProperty().addListener(anchorBoundsListener);
            observedAnchor.localToSceneTransformProperty().addListener(anchorBoundsListener);
        }
    }

    private void attachWindowListeners(Window win) {
        if (win==null) return;
        win.xProperty().addListener(geometryListener);
        win.yProperty().addListener(geometryListener);
        win.widthProperty().addListener(geometryListener);
        win.heightProperty().addListener(geometryListener);
    }

    private void detachWindowListeners(Window win) {
        if (win==null) return;
        win.xProperty().removeListener(geometryListener);
        win.yProperty().removeListener(geometryListener);
        win.widthProperty().removeListener(geometryListener);
        win.heightProperty().removeListener(geometryListener);
    }

    private void attachHighlightRoot(Pane rootPane) {
        if (observedRoot!=rootPane) {
            if (observedRoot!=null) {
                observedRoot.widthProperty().removeListener(geometryListener);
                observedRoot.heightProperty().removeListener(geometryListener);
                observedRoot.getChildren().remove(highlightLayer);
            }
            observedRoot=rootPane;
            observedRoot.widthProperty().addListener(geometryListener);
            observedRoot.heightProperty().addListener(geometryListener);
        }
        if (!rootPane.getChildren().contains(highlightLayer)) {
            rootPane.getChildren().add(highlightLayer);
        }
        highlightLayer.setViewOrder(-100.0);
    }

    private void detachHighlight() {
        if (observedRoot!=null) {
            observedRoot.widthProperty().removeListener(geometryListener);
            observedRoot.heightProperty().removeListener(geometryListener);
            observedRoot.getChildren().remove(highlightLayer);
            observedRoot=null;
        } else if (highlightLayer.getParent() instanceof Pane p) {
            p.getChildren().remove(highlightLayer);
        }
    }

    private void syncHighlightAndPosition() {
        if (ended) return;
        Scene targetScene=anchor==null ? null : anchor.getScene();
        if (anchor!=null && targetScene!=null && highlightLayer.getScene()==targetScene
                && highlightLayer.getParent() instanceof Pane rootPane) {
            double rw=Math.max(1.0,rootPane.getWidth()),rh=Math.max(1.0,rootPane.getHeight());
            highlightLayer.resizeRelocate(0,0,rw,rh);
            Bounds bounds=highlightLayer.sceneToLocal(anchor.localToScene(anchor.getLayoutBounds()));
            if (anchor.isVisible() && bounds!=null && bounds.getWidth()>0 && bounds.getHeight()>0) {
                Color focus=Ui.fxColor(ColorRole.FOCUS);
                highlightRect.setStroke(focus);
                highlightRect.setFill(focus.deriveColor(0,1.0,1.0,0.09));
                boolean closeTarget=steps.get(step).surface().equals("close");
                double pad=closeTarget ? -2.0 : 2.0;
                double x0=Math.max(1.5,bounds.getMinX()-pad);
                double y0=Math.max(1.5,bounds.getMinY()-pad);
                double x1=Math.min(rw-1.5,bounds.getMaxX()+pad);
                double y1=Math.min(rh-1.5,bounds.getMaxY()+pad);
                highlightRect.setX(x0);
                highlightRect.setY(y0);
                highlightRect.setWidth(Math.max(2.0,x1-x0));
                highlightRect.setHeight(Math.max(2.0,y1-y0));
                highlightRect.setVisible(x1>x0 && y1>y0);
            } else {
                highlightRect.setVisible(false);
            }
        } else {
            highlightRect.setVisible(false);
        }
        position();
    }

    // Work in one coordinate system (screen logical pixels for shown windows).
    // Consider both sides of *every* obstruction, not only the active menu row:
    // a compact menu and its submenu can occupy different sides on a small monitor.
    private static Point2D place(Rectangle2D area,List<Rectangle2D> avoid,double w,double h) {
        if (area.getWidth()<w+8 || area.getHeight()<h+8) return null;
        Rectangle2D a=avoid.getFirst();
        List<Double> xs=new ArrayList<>(List.of(a.getMinX(),a.getMaxX()-w));
        List<Double> ys=new ArrayList<>(List.of(a.getMaxY()+9,a.getMinY()));
        for (Rectangle2D b:avoid) {
            xs.add(b.getMaxX()+9); xs.add(b.getMinX()-w-9);
            ys.add(b.getMaxY()+9); ys.add(b.getMinY()-h-9);
        }
        double best=Double.POSITIVE_INFINITY;
        Point2D pos=null;
        for (double cy:ys) for (double cx:xs) {
            double x=Math.clamp(cx,area.getMinX()+4,area.getMaxX()-w-4);
            double y=Math.clamp(cy,area.getMinY()+4,area.getMaxY()-h-4);
            if (avoid.stream().anyMatch(b -> b.intersects(x-3,y-3,w+6,h+6))) continue;
            double score=Math.hypot(x-a.getMinX(),y-a.getMaxY()-9);
            if (score<best) { best=score; pos=new Point2D(x,y); }
        }
        return pos;
    }

    private boolean positioning;
    private void position() {
        if (positioning || cardRoot==null || targetWindow==null) return;
        positioning=true;
        try {
            Stage host=hostStage();
            Point2D origin=cardRoot.localToScreen(0,0);
            boolean live=origin!=null && host.isShowing();
            if (!live) origin=Point2D.ZERO;
            Bounds b=anchor==null ? null : live ? anchor.localToScreen(anchor.getLayoutBounds())
                    : anchor.localToScene(anchor.getLayoutBounds());
            List<Rectangle2D> avoid=new ArrayList<>();
            avoid.add(b==null ? new Rectangle2D(origin.getX(),origin.getY(),1,1)
                    : new Rectangle2D(b.getMinX(),b.getMinY(),b.getWidth(),b.getHeight()));
            if (live) for (Window w:Window.getWindows()) {
                if (w!=overflow && w instanceof PopupWindow && related(w) && w.getWidth()>0 && w.getHeight()>0)
                    avoid.add(new Rectangle2D(w.getX(),w.getY(),w.getWidth(),w.getHeight()));
            }
            double width=Math.clamp(cardRoot.getWidth()-8,280,368);
            card.applyCss();
            double height=Math.ceil(card.prefHeight(width));
            Rectangle2D area=new Rectangle2D(origin.getX(),origin.getY(),cardRoot.getWidth(),cardRoot.getHeight());
            Point2D pt=place(area,avoid,width,height);
            if (pt==null && avoid.size()==1 && steps.get(step).surface().equals("divider-horizontal")) {
                // In a narrow window the vertical divider can bisect all usable space.
                // Keep its top reachable without moving the card into a mouse-only popup.
                Rectangle2D divider=avoid.getFirst();
                pt=place(area,List.of(new Rectangle2D(divider.getMinX(),divider.getMinY(),
                        divider.getWidth(),Math.min(48,divider.getHeight()))),width,height);
            }
            if (pt==null && live && host.isFocused()) {
                List<Screen> screens=Screen.getScreensForRectangle(avoid.getFirst());
                if (!screens.isEmpty()) pt=place(screens.getFirst().getVisualBounds(),avoid,width,height);
                if (pt!=null) {
                    card.setVisible(true);
                    if (!overflow.isShowing()) {
                        cardRoot.getChildren().remove(card);
                        overflow.getContent().setAll(card);
                        card.resizeRelocate(0,0,width,height);
                        overflow.show(host,pt.getX(),pt.getY());
                    } else {
                        card.resizeRelocate(0,0,width,height);
                        overflow.setX(pt.getX()); overflow.setY(pt.getY());
                    }
                    card.layout();
                    return;
                }
            }
            if (overflow.getContent().contains(card)) {
                overflow.hide(); overflow.getContent().clear();
                cardRoot.getChildren().add(card);
            }
            card.setVisible(pt!=null || !live);
            card.resizeRelocate(pt==null ? 4 : pt.getX()-origin.getX(),
                    pt==null ? 4 : pt.getY()-origin.getY(),width,height);
            // This unmanaged overlay is its own layout root. Lay out its
            // buttons now, including immediately after the step changes.
            card.layout();
        } finally { positioning=false; }
    }

    public void finish(boolean completed) {
        if (ended) return;
        if (firstRun) workspace.tutorialStatus(completed ? StateStore.Tutorial.COMPLETED : StateStore.Tutorial.SKIPPED);
        dispose();
    }

    public boolean ended() { return ended; }

    public void dispose() {
        if (!ended) {
            ended=true;
            Window.getWindows().removeListener(windowsChanged);
            for (Window w:Window.getWindows()) if (w instanceof Stage && related(w)) w.focusedProperty().removeListener(focusChanged);
            bindAnchorObserver(null);
            detachWindowListeners(targetWindow);
            detachHighlight();
            detachCard();
            targetWindow=null;
            anchor=null;
        }
    }
}
