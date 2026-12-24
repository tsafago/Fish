package fish.ui;

import fish.model.AppTheme;
import fish.model.Appearance;
import fish.model.Profile;
import fish.model.Shortcuts;
import fish.model.StateStore;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import javafx.css.PseudoClass;
import javafx.event.Event;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.stage.Window;
import static fish.ui.FxTestSupport.*;

/**
 * What 0.11 changed in the window and in Settings: host keys under Inserts with no Host menu, mouse back and
 * forward through Settings, profile rows that show a name only and delete without asking, a profile color that
 * follows a rename, an evenly drawn icon button, and a header and footer that state each fact once.
 */
public final class ZeroElevenSmoke {
    private static int checks;

    private static void check(boolean passed,String detail) {
        if (!passed) throw new AssertionError(detail);
        checks++;
    }

    private static List<String> texts(Menu menu) {
        List<String> result=new ArrayList<>();
        for (MenuItem item:menu.getItems()) result.add(item instanceof SeparatorMenuItem ? "-" : item.getText());
        return result;
    }

    private static void sideButton(Preferences settings,MouseButton button) {
        Node target=settings.dialog().getScene().getRoot();
        for (var type:List.of(MouseEvent.MOUSE_PRESSED,MouseEvent.MOUSE_RELEASED,MouseEvent.MOUSE_CLICKED))
            Event.fireEvent(target,new MouseEvent(type,40,40,40,40,button,1,false,false,false,false,
                    false,false,false,button==MouseButton.BACK && type==MouseEvent.MOUSE_PRESSED,
                    button==MouseButton.FORWARD && type==MouseEvent.MOUSE_PRESSED,false,false,true,null));
    }

    /** The category showing and, when one of its topics is open, that topic. */
    private static String place(Preferences settings) throws Exception {
        Object page=((Map<?,?>)field(settings,"topicPages")).get(settings.category());
        Object topic=page==null ? null : field(page,"active");
        return settings.category()+(topic==null ? "" : " > "+topic);
    }

    @SuppressWarnings("unchecked")
    private static List<ListCell<Profile>> rows(ListView<Profile> list) {
        return list.lookupAll(".list-cell").stream().map(n -> (ListCell<Profile>)n).filter(c -> !c.isEmpty() && c.getItem()!=null)
                .sorted(Comparator.comparingInt(ListCell::getIndex)).toList();
    }

    private static Profile named(Workspace w,String name) {
        return w.profileList().stream().filter(p -> p.name().equals(name)).findFirst().orElseThrow();
    }

    private static void savedBindings(StateStore store) throws Exception {
        check(Shortcuts.commands().stream().noneMatch(command -> command.title().startsWith("Last pane notice")),
                "The retired command is not offered for a shortcut");
        Properties old=StateStore.properties(StateStore.freshState());
        old.setProperty("binding.Last pane notice...","ctrl alt L");
        StateStore.State loaded=store.decode(old);
        check(!loaded.shortcuts().containsKey("Last pane notice...") && !loaded.shortcuts().containsValue("ctrl alt L"),
                "A workspace saved by 0.10.11 with a shortcut for the retired command opens, without that shortcut");
        check(!StateStore.properties(loaded).containsKey("binding.Last pane notice..."),"The retired shortcut is not written back");
    }

    private static void menus(Workspace w) throws Exception {
        MenuBar bar=(MenuBar)field(w,"menuBar");
        check(bar.getMenus().stream().map(Menu::getText).toList().equals(List.of("Session","Edit","Inserts","Panes","View","Help")),
                "The menu bar has no Host menu: "+bar.getMenus().stream().map(Menu::getText).toList());
        List<String> inserts=texts(bar.getMenus().get(2));
        int tail=inserts.size()-5;
        check(inserts.subList(tail,inserts.size()).equals(List.of("-","Reset","Attention","System Request","Send host key...")),
                "Inserts ends with the host keys in a section of their own, Send host key last: "+inserts);
        for (Menu menu:bar.getMenus())
            check(texts(menu).stream().noneMatch(text -> text!=null && text.startsWith("Last pane notice")),menu.getText()+" still offers Last pane notice");
    }

    private static void history(Workspace w) throws Exception {
        w.preferencesDialog("Appearance");
        Preferences settings=w.tutorialPreferences();
        check(place(settings).equals("Appearance"),"Settings opens on Appearance");
        sideButton(settings,MouseButton.BACK);
        sideButton(settings,MouseButton.FORWARD);
        check(place(settings).equals("Appearance"),"With nowhere to go the side buttons do nothing");
        settings.openTopic("Appearance","Font and cursor");
        settings.select("Profiles");
        settings.select("General");
        settings.openTopic("General","Terminal input");
        check(place(settings).equals("General > Terminal input"),"Fixture route: "+place(settings));
        List<String> back=new ArrayList<>();
        for (int i=0;i<5;i++) { sideButton(settings,MouseButton.BACK); back.add(place(settings)); }
        check(back.equals(List.of("General","Profiles","Appearance > Font and cursor","Appearance","Appearance")),
                "Back retraces every page and topic, then stops at the first: "+back);
        List<String> forward=new ArrayList<>();
        for (int i=0;i<5;i++) { sideButton(settings,MouseButton.FORWARD); forward.add(place(settings)); }
        check(forward.equals(List.of("Appearance > Font and cursor","Profiles","General","General > Terminal input","General > Terminal input")),
                "Forward returns the same way and stops at the last: "+forward);
        sideButton(settings,MouseButton.BACK);
        sideButton(settings,MouseButton.BACK);
        settings.select("Updates");
        sideButton(settings,MouseButton.FORWARD);
        check(place(settings).equals("Updates"),"Going somewhere new drops what lay forward");
        sideButton(settings,MouseButton.BACK);
        check(place(settings).equals("Profiles"),"Back from a new page returns to where it was opened from: "+place(settings));
        settings.forceDispose();
    }

    private static void profiles(Workspace w) throws Exception {
        ProfilesPage page=new ProfilesPage(w,named(w,"Production"));
        layout(page.stage());
        ProfilesEditor editor=page.editor;
        ListView<Profile> list=editor.profileListView();
        List<ListCell<Profile>> rows=rows(list);
        check(rows.size()==3,"One row per profile");
        for (ListCell<Profile> row:rows) {
            List<String> shown=row.lookupAll(".label").stream().map(n -> ((Label)n).getText()).filter(t -> t!=null && !t.isEmpty()).toList();
            check(shown.equals(List.of(row.getItem().name())) && row.getAccessibleText().equals(row.getItem().name()),
                    "A profile row shows and announces the name only: "+shown);
        }

        // The delete button: square, and the same edge on every side whether or not it has keyboard focus.
        Button delete=(Button)rows.get(1).lookup(".fish-profile-delete");
        delete.visibleProperty().unbind();
        delete.setVisible(true);
        layout(page.stage());
        double width=delete.getWidth(),height=delete.getHeight();
        check(width==height,"The delete button is square: "+width+" x "+height);
        delete.pseudoClassStateChanged(PseudoClass.getPseudoClass("focus-visible"),true);
        layout(page.stage());
        var stroke=delete.getBorder().getStrokes().getFirst();
        var ring=stroke.getTopStroke();
        check(ring.equals(stroke.getRightStroke()) && ring.equals(stroke.getBottomStroke()) && ring.equals(stroke.getLeftStroke())
                        && ((javafx.scene.paint.Color)ring).getOpacity()==1
                        && stroke.getWidths().getTop()==stroke.getWidths().getBottom() && stroke.getWidths().getLeft()==stroke.getWidths().getRight()
                        && stroke.getWidths().getTop()==stroke.getWidths().getLeft(),
                "Keyboard focus draws one even ring, not an underline");
        check(delete.getWidth()==width && delete.getHeight()==height,"The focus ring does not change the button's size");
        delete.pseudoClassStateChanged(PseudoClass.getPseudoClass("focus-visible"),false);
        var radii=delete.getBackground().getFills().getFirst().getRadii();
        check(radii.isUniform(),"The pressed and hover background has the same corner all round");

        // Deleting asks nothing, whether or not the profile is the one open in the form.
        int windows=Window.getWindows().size();
        check("Delete Development".equals(delete.getAccessibleText()),"Fixture row");
        delete.fire();
        check(w.profileList().stream().noneMatch(p -> p.name().equals("Development")) && Window.getWindows().size()==windows
                        && list.getItems().size()==2 && list.getSelectionModel().getSelectedItem().name().equals("Production"),
                "Delete removes another profile at once and leaves the open one selected");
        editor.show(named(w,"Reporting"));
        layout(page.stage());
        ((Button)rows(list).get(1).lookup(".fish-profile-delete")).fire();
        check(w.profileList().size()==1 && Window.getWindows().size()==windows && list.getSelectionModel().getSelectedItem().name().equals("Production"),
                "Deleting the open profile needs no confirmation and opens the one that remains");

        // A color that still follows the name keeps following it when the profile is renamed.
        editor.addButton().fire();
        editor.nameField().setText("Blue desk");
        check(named(w,"Blue desk").theme().equals("Azure vivid"),"A new profile takes the color its name names");
        page.dispose();

        ProfilesPage again=new ProfilesPage(w,named(w,"Blue desk"));
        ProfilesEditor reopened=again.editor;
        reopened.nameField().setText("Red desk");
        check(named(w,"Red desk").theme().equals("Crimson vivid") && "Crimson vivid".equals(reopened.terminalColorCombo().getValue()),
                "Renaming an existing profile recolors it and shows the new color");
        reopened.nameField().setText("Desk");
        check(named(w,"Desk").theme().equals(Profile.INHERIT_PALETTE),"A name that names no color returns to the default color");
        reopened.terminalColorCombo().setValue("Ice");
        reopened.nameField().setText("Green desk");
        check(named(w,"Green desk").theme().equals("Ice"),"A color chosen by hand survives a rename");
        again.dispose();

        ProfilesPage later=new ProfilesPage(w,named(w,"Green desk"));
        later.editor.nameField().setText("Red desk");
        check(named(w,"Red desk").theme().equals("Ice"),"and still does after Settings has been closed and reopened");
        later.dispose();
    }

    /** Header and footer text for a set of choices, as "header | footer". */
    private static String bars(Workspace w,Appearance.PaneInfo info) throws Exception {
        Appearance a=w.appearanceSettings();
        w.appearanceSettings(a.withLayout(a.outline(),info));
        SessionPane pane=w.active();
        pane.updateHeader();
        pane.updateOia();
        String header=((Label)field(pane,"title")).getText()+" "+((Label)field(pane,"connection")).getText();
        return header.strip()+" | "+((Label)field(pane,"oia")).getText();
    }

    private static void headerAndFooter(Workspace w) throws Exception {
        Appearance.PaneInfo defaults=Appearance.PaneInfo.defaults();
        check(defaults.equals(new Appearance.PaneInfo(true,true,true,false,true,true,true,true,true)),"Defaults: "+defaults);
        String shown=bars(w,defaults);
        check(shown.startsWith("Production | Connected  24x80  ") && shown.endsWith("  DEMOA2"),"Default header and footer: "+shown);
        String all=bars(w,new Appearance.PaneInfo(true,true,true,true,true,true,true,true,true));
        check(all.startsWith("Production 127.0.0.1 | Connected  24x80  "),"Everything on: "+all);
        for (String fact:List.of("Connected","DEMOA2","127.0.0.1","Production"))
            check(all.indexOf(fact)==all.lastIndexOf(fact),"\""+fact+"\" appears once with everything on: "+all);
        bars(w,defaults);
    }

    public static void main(String[] args) throws Exception {
        try (SettingsFixture fixture=new SettingsFixture("zero-eleven",AppTheme.Charcoal,"DEMOA2")) {
            Workspace w=fixture.window;
            fixture.addSampleProfiles();
            savedBindings(fixture.store);
            fx(() -> { menus(w); return null; });
            fx(() -> { w.active().connectOnStartup(); return null; });
            await(() -> fx(() -> w.active().connected() && w.active().screen().getScreenFields().getSize()>0),"Demo host did not connect");
            fx(() -> { headerAndFooter(w); return null; });
            fx(() -> { history(w); return null; });
            fx(() -> { profiles(w); return null; });
            fixture.settle("Profile edits did not save");
            check(fixture.store.load().profiles().stream().map(Profile::name).toList().equals(List.of("Production","Red desk")),
                    "Deletions and the rename are what was saved");
        }
        System.out.println("0.11: host keys under Inserts, Settings back and forward, name-only profile rows, delete without asking, "
                +"color follows a rename, even icon button, and single-statement header and footer passed ("+checks+" checks).");
        Ui.finishTestRun();
    }
}
