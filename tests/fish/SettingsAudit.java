package fish.ui;

import java.nio.file.*;
import java.util.*;
import javafx.geometry.Bounds;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.*;
import javafx.stage.Stage;
import fish.demo.DemoHost;
import fish.model.*;
import fish.update.Updates;

/**
 * Counts, for every Settings page, how each value control is presented: inside a title / dotted leader / control row
 * or not, as a switch or a checkbox, with its label beside it or above it, and where its right edge falls.
 * Offscreen; isolated state. Search filters and controls inside table or list cells are not settings and are left out.
 */
public final class SettingsAudit {
    private record Tally(int controls,int inRows,int checkboxes,int switches,int labelsAbove,Set<Integer> rightEdges) {}

    private static boolean shown(Node node) {
        for (Node n=node;n!=null;n=n.getParent()) if (!n.isVisible()) return false;
        return true;
    }

    private static Node ancestor(Node node,String styleClass) {
        for (Node n=node.getParent();n!=null;n=n.getParent()) if (n.getStyleClass().contains(styleClass)) return n;
        return null;
    }

    private static boolean inCell(Node node) {
        for (Node n=node.getParent();n!=null;n=n.getParent()) if (n instanceof Cell<?>) return true;
        return false;
    }

    private static void collect(Node node,List<Node> out) {
        if (!node.isVisible()) return;
        out.add(node);
        if (node instanceof Parent parent) for (Node child:parent.getChildrenUnmodifiable()) collect(child,out);
    }

    private static Tally tally(Parent content) {
        List<Node> nodes=new ArrayList<>();
        collect(content,nodes);
        List<Label> labels=nodes.stream().filter(n -> n instanceof Label l && l.getText()!=null && !l.getText().isBlank()).map(n -> (Label)n).toList();
        int controls=0,inRows=0,checkboxes=0,switches=0,above=0;
        Set<Integer> edges=new TreeSet<>();
        for (Node node:nodes) {
            boolean value=node instanceof TextInputControl || node instanceof ComboBoxBase<?> || node instanceof Slider || node instanceof CheckBox;
            if (!value || inCell(node) || !shown(node)) continue;
            // A text field that lives inside an editable combo box or spinner is part of that control.
            if (node instanceof TextInputControl && (ancestor(node,"combo-box")!=null || ancestor(node,"spinner")!=null)) continue;
            if (node instanceof TextField field && field.getPromptText()!=null && field.getPromptText().startsWith("Find")) continue;
            Bounds bounds=node.localToScene(node.getBoundsInLocal());
            if (bounds.getWidth()<=0 || bounds.getHeight()<=0) continue;
            controls++;
            if (node instanceof CheckBox box) {
                if (box.getStyleClass().contains("fish-setting-switch")) switches++; else checkboxes++;
            }
            Node row=ancestor(node,"fish-setting-row");
            boolean leader=row instanceof Parent p && p.lookupAll(".fish-setting-leader").stream().anyMatch(SettingsAudit::shown);
            if (leader) {
                inRows++;
                // The row's last part is the whole control: a field with its icon, a colour strip, a switch's track.
                Node edge=node instanceof CheckBox && node.lookup(".box")!=null ? node.lookup(".box") : node;
                for (Node n=node;n!=null && n!=row;n=n.getParent()) if (n.getParent()==row) edge=node instanceof CheckBox ? edge : n;
                Bounds e=edge.localToScene(edge.getBoundsInLocal());
                edges.add((int)Math.round(e.getMaxX()));
            }
            for (Label label:labels) {
                if (label==node || label.getParent()==node || ancestor(label,"check-box")!=null) continue;
                Bounds l=label.localToScene(label.getBoundsInLocal());
                double gap=bounds.getMinY()-l.getMaxY();
                if (gap>=0 && gap<16 && Math.abs(l.getMinX()-bounds.getMinX())<8) { above++; break; }
            }
        }
        return new Tally(controls,inRows,checkboxes,switches,above,edges);
    }

    public static void main(String[] args) throws Exception {
        Path report=args.length>0 ? Path.of(args[0]).toAbsolutePath() : null;
        Ui.install();
        Path root=Files.createTempDirectory(Path.of("build"),"settings-audit-");
        StringBuilder text=new StringBuilder();
        try (DemoHost host=new DemoHost()) {
            StateStore store=new StateStore(root);
            Profile first=new Profile(UUID.randomUUID(),"Production","127.0.0.1",host.port(),"DEMOA2","",false,false,"37","Phosphor","None",1,Map.of(),"");
            StateStore.State state=new StateStore.State(List.of(first),new Layout.Leaf(UUID.randomUUID(),first.id()),1120,760,
                    AppTheme.Charcoal,first.id(),Map.of(),true,Appearance.defaults(),StateStore.Tutorial.SKIPPED,false,
                    new UpdateSettings(false,UpdateSettings.Channel.PREVIEW_PATCHES,""));
            store.save(state);
            ApplicationWindows app=FxTestSupport.fx(() -> {
                ApplicationWindows result=new ApplicationWindows(store,root.resolve("absent-credentials.ps1"),false,false,
                        (s,initial,helper,demo) -> new Workspace(s,initial,helper,demo,new Updates(
                                (uri,target,limit,cancel,progress) -> target.write("[]".getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                                new Updates.Platform() {
                                    @Override public void inspectAndMark(Path path) { throw new AssertionError("No installer"); }
                                    @Override public void launch(Path path,String hash,long pid,Path data) { throw new AssertionError("No installer"); }
                                }),(owner,message) -> false,false),store::save);
                result.restore(state);
                FxTestSupport.layout(result.windows().getFirst());
                return result;
            });
            Workspace w=FxTestSupport.fx(() -> app.windows().getFirst());
            FxTestSupport.fx(() -> {
                w.putProfile(new Profile(UUID.randomUUID(),"Development","dev.example.com",23,"DEVDSP01","QPGMR",true,true,"37","Ice","None",1,Map.of(),""));
                return null;
            });
            FxTestSupport.await(() -> !app.saving(),"Initial state did not save");
            Preferences p=FxTestSupport.fx(() -> { w.preferences("Appearance"); return w.tutorialPreferences(); });
            Stage dialog=p.dialog();
            Map<String,List<String>> topics=new LinkedHashMap<>();
            topics.put("Appearance",List.of("Window appearance","Terminal colors","Font and cursor","Panes and motion"));
            topics.put("General",List.of("When Fish opens","Terminal input","Workspace maintenance"));
            topics.put("Updates",List.of("Release channel","Startup checks"));
            String header=String.format(Locale.ROOT,"%-38s %8s %8s %10s %8s %12s  %s","Settings page","controls","in rows","checkboxes","switches","label above","right edge of row controls (px)");
            text.append(header).append('\n').append("-".repeat(header.length())).append('\n');
            int[] total=new int[5];
            Set<Integer> allEdges=new TreeSet<>();
            for (String category:Preferences.CATEGORIES) {
                List<String> pages=topics.containsKey(category) ? topics.get(category) : List.of("");
                for (String topic:pages) {
                    Tally t=FxTestSupport.fx(() -> {
                        if (topic.isEmpty()) p.select(category); else p.openTopic(category,topic);
                        Parent content=(Parent)dialog.getScene().getRoot().lookup(".fish-settings");
                        // Collapsed groups hide settings; open them so every one is counted.
                        for (Node pane:content.lookupAll(".titled-pane")) if (pane instanceof TitledPane titled && shown(titled)) { titled.setAnimated(false); titled.setExpanded(true); }
                        FxTestSupport.layout(dialog);
                        return tally(content);
                    });
                    String name=Preferences.categoryLabel(category)+(topic.isEmpty() ? "" : " > "+topic);
                    text.append(String.format(Locale.ROOT,"%-38s %8d %8d %10d %8d %12d  %s%n",name,t.controls(),t.inRows(),t.checkboxes(),t.switches(),t.labelsAbove(),t.rightEdges()));
                    total[0]+=t.controls(); total[1]+=t.inRows(); total[2]+=t.checkboxes(); total[3]+=t.switches(); total[4]+=t.labelsAbove();
                    allEdges.addAll(t.rightEdges());
                }
            }
            text.append("-".repeat(header.length())).append('\n');
            text.append(String.format(Locale.ROOT,"%-38s %8d %8d %10d %8d %12d  %s%n","All pages",total[0],total[1],total[2],total[3],total[4],allEdges));
            FxTestSupport.await(() -> !app.saving(),"Settings did not settle");
            FxTestSupport.fx(() -> { p.forceDispose(); app.quit(); return null; });
        } finally {
            FxTestSupport.closeAllWindows();
            try { FxTestSupport.deleteTree(root); } catch (java.io.IOException ignored) {}
        }
        System.out.print(text);
        if (report!=null) Files.writeString(report,text.toString());
        Ui.finishTestRun();
    }
}
