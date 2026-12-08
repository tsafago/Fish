package fish.ui;

import fish.Main;
import fish.model.Profile;
import fish.model.StateStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javafx.application.Platform;
import javafx.css.PseudoClass;
import javafx.event.Event;
import javafx.event.EventType;
import javafx.geometry.Point3D;
import javafx.scene.Node;
import javafx.scene.control.ButtonBase;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseDragEvent;
import javafx.scene.input.PickResult;
import static fish.ui.FxTestSupport.*;

/** Settings > Profiles list: one "New profile" action, a delete button on the row under the pointer, and reordering by drag. */
public final class ProfilesListSmoke {
    private static void check(boolean passed,String detail) {
        if (!passed) throw new AssertionError(detail);
    }

    private static List<String> names(Workspace w) { return w.profileList().stream().map(Profile::name).toList(); }

    @SuppressWarnings("unchecked")
    private static List<ListCell<Profile>> rows(ListView<Profile> list) {
        return list.lookupAll(".list-cell").stream().map(n -> (ListCell<Profile>)n).filter(c -> !c.isEmpty() && c.getItem()!=null)
                .sorted(Comparator.comparingInt(ListCell::getIndex)).toList();
    }

    private static void drag(ListCell<Profile> cell,EventType<MouseDragEvent> type,double y) {
        var hit=new PickResult(cell,new Point3D(10,y,0),0);
        // Built for another source, so the handler receives it in the row's own coordinates as a real one would be.
        Event.fireEvent(cell,new MouseDragEvent(cell.getListView(),cell,type,10,y,0,0,MouseButton.PRIMARY,1,
                false,false,false,false,true,false,false,false,false,hit,cell));
    }

    /** Drops {@code moving} on the upper or lower half of the row showing {@code onto}, the way a drag ends. */
    private static void drop(ProfilesEditor editor,String moving,String onto,boolean lowerHalf) throws Exception {
        ListView<Profile> list=editor.profileListView();
        Profile profile=list.getItems().stream().filter(p -> p.name().equals(moving)).findFirst().orElseThrow();
        ListCell<Profile> target=rows(list).stream().filter(c -> c.getItem().name().equals(onto)).findFirst().orElseThrow();
        double y=target.getHeight()*(lowerHalf ? .75 : .25);
        setField(editor,"dragged",profile);
        drag(target,MouseDragEvent.MOUSE_DRAG_OVER,y);
        PseudoClass cue=PseudoClass.getPseudoClass(lowerHalf ? "drop-below" : "drop-above");
        check(target.getPseudoClassStates().contains(cue)!=moving.equals(onto),"Every row but the dragged one shows where the profile will land");
        drag(target,MouseDragEvent.MOUSE_DRAG_RELEASED,y);
        check(target.getPseudoClassStates().stream().noneMatch(s -> s.getPseudoClassName().startsWith("drop-")) && field(editor,"dragged")==null,
                "Dropping clears the cue and ends the drag");
    }

    private static boolean shown(Node node) {
        for (Node n=node;n!=null;n=n.getParent()) if (!n.isVisible()) return false;
        return true;
    }

    /** True when this run may set a node's hover state; that needs --add-opens javafx.graphics/javafx.scene=ALL-UNNAMED. */
    private static boolean hover(Node node,boolean value) throws Exception {
        try {
            var method=Node.class.getDeclaredMethod("setHover",boolean.class);
            method.setAccessible(true);
            method.invoke(node,value);
            return true;
        } catch (java.lang.reflect.InaccessibleObjectException e) { return false; }
    }

    public static void main(String[] args) throws Exception {
        Ui.install();
        var closed=new CountDownLatch(1);
        Path root=Files.createTempDirectory(Path.of("build"),"profiles-list-");
        boolean hovered;
        try {
            StateStore store=new StateStore(root);
            var state=Main.demoState(1);
            Workspace w=fx(() -> {
                var workspace=new Workspace(store,state,Path.of("scripts","credential-store.ps1"),true);
                workspace.onClosed(closed::countDown);
                layout(workspace);
                return workspace;
            });
            try {
                fx(() -> {
                    // Settings opens on one page; the others join the window when they are opened.
                    w.preferencesDialog("Appearance");
                    Preferences settings=w.tutorialPreferences();
                    javafx.scene.Scene scene=settings.dialog().getScene();
                    check(settings.attachedPages()==1 && scene.lookup("#prefs-clickable-links")==null,
                            "Opening Settings builds only the page it opens on");
                    settings.select("General");
                    check(settings.attachedPages()==2 && scene.lookup("#prefs-clickable-links")!=null,
                            "A page is complete the moment it is opened");
                    settings.warm();
                    check(settings.attachedPages()==Preferences.CATEGORIES.size() && "General".equals(settings.category())
                            && scene.lookup(".fish-profile-list")!=null && !shown(scene.lookup(".fish-profile-list"))
                            && scene.lookup("#prefs-primary-color-editor")!=null && !shown(scene.lookup("#prefs-primary-color-editor"))
                            && shown(settings.navigationList()),
                            "Preparing every page shows none of the others");
                    settings.forceDispose();
                    return null;
                });
                ProfilesPage page=fx(() -> {
                    ProfilesPage result=new ProfilesPage(w,w.profileList().getFirst());
                    layout(result.stage());
                    return result;
                });
                hovered=fx(() -> {
                    ProfilesEditor editor=page.editor;
                    ListView<Profile> list=editor.profileListView();
                    check(names(w).equals(List.of("Main","Customers","Orders")),"Fixture order");
                    for (String gone:List.of("Move up","Move down","Duplicate","Duplicate profile","Delete","Done","Connect","Apply"))
                        check(button(page.stage(),gone)==null,"Settings > Profiles has no \""+gone+"\" button");
                    check(button(page.stage(),"New profile")!=null,"New profile is the one list action");
                    List<ListCell<Profile>> rows=rows(list);
                    check(rows.size()==3,"One row per profile");
                    List<Node> deletes=rows.stream().map(r -> r.lookup(".fish-profile-delete")).toList();
                    check(deletes.stream().allMatch(d -> d instanceof ButtonBase && !d.isVisible()),
                            "No row shows its delete button until the pointer is over it");
                    check("Delete Customers".equals(deletes.get(1).getAccessibleText()),"Each delete button names its own profile");
                    boolean canHover=hover(rows.get(1),true);
                    if (canHover) {
                        check(deletes.get(1).isVisible() && !deletes.get(0).isVisible() && !deletes.get(2).isVisible(),
                                "Only the row under the pointer shows its delete button");
                        setField(editor,"dragged",rows.get(1).getItem());
                        // The binding does not watch the drag; a row is re-hovered as the pointer moves.
                        hover(rows.get(1),false); hover(rows.get(1),true);
                        check(!deletes.get(1).isVisible(),"The delete button stays out of the way during a drag");
                        setField(editor,"dragged",null);
                        hover(rows.get(1),false);
                        check(!deletes.get(1).isVisible(),"Leaving the row hides it again");
                    }

                    drop(editor,"Orders","Main",false);
                    check(names(w).equals(List.of("Orders","Main","Customers")),"Dropping on a row's upper half places the profile above it: "+names(w));
                    layout(page.stage());
                    drop(editor,"Orders","Customers",true);
                    check(names(w).equals(List.of("Main","Customers","Orders")),"Dropping on a row's lower half places it below: "+names(w));
                    layout(page.stage());
                    drop(editor,"Main","Customers",false);
                    check(names(w).equals(List.of("Main","Customers","Orders")),"Dropping a profile where it already is changes nothing");
                    drop(editor,"Customers","Customers",true);
                    check(names(w).equals(List.of("Main","Customers","Orders")),"A profile cannot be dropped on itself");
                    check(list.getSelectionModel().getSelectedItem().name().equals("Main")
                            && list.getItems().stream().map(Profile::name).toList().equals(names(w)),"The list follows the saved order and keeps its selection");

                    list.getSelectionModel().select(0);
                    Event.fireEvent(list,new KeyEvent(KeyEvent.KEY_PRESSED,"","",KeyCode.DOWN,false,true,false,false));
                    check(names(w).equals(List.of("Customers","Main","Orders")),"Ctrl+Down moves the selected profile without a mouse: "+names(w));
                    Event.fireEvent(list,new KeyEvent(KeyEvent.KEY_PRESSED,"","",KeyCode.UP,false,true,false,false));
                    check(names(w).equals(List.of("Main","Customers","Orders")),"Ctrl+Up moves it back");
                    drop(editor,"Main","Orders",true);
                    return canHover;
                });
                await(() -> !fx(() -> page.settings.saving()),"Reordering did not settle");
                await(() -> store.load().profiles().stream().map(Profile::name).toList().equals(List.of("Customers","Orders","Main")),
                        "The new order was not saved");
                fx(() -> { page.dispose(); return null; });
            } finally {
                Platform.runLater(() -> w.close(true));
                closed.await(10,TimeUnit.SECONDS);
            }
        } finally {
            closeAllWindows();
            try { deleteTree(root); } catch (java.io.IOException ignored) {}
        }
        System.out.println("Profiles list: single New profile action, per-row delete "+(hovered ? "shown on hover only" : "hidden at rest (hover not exercised in this run)")
                +", drop above and below, keyboard reorder, and saved order passed.");
        Ui.finishTestRun();
    }
}
