package fish.ui;

import fish.Main;
import fish.demo.DemoHost;
import fish.model.StateStore;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.event.EventType;
import javafx.geometry.Point2D;
import javafx.geometry.Point3D;
import javafx.scene.control.CheckBox;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.PickResult;
import org.tn5250j.Session5250;
import org.tn5250j.framework.tn5250.Screen5250;
import static fish.demo.DemoScreens.*;
import static fish.ui.FxTestSupport.*;
import static org.tn5250j.TN5250jConstants.*;

/** Web addresses in host text: what counts as one, what is never opened, and the click that opens it. */
public final class TerminalLinksSmoke {
    private static void check(boolean passed,String detail) {
        if (!passed) throw new AssertionError(detail);
    }

    private static char[] plane(Screen5250 screen,int id) {
        char[] result=new char[screen.getScreenLength()+1];
        screen.GetScreen(result,result.length,id);
        return result;
    }

    private static void addresses() {
        check("https://example.com/docs".equals(TerminalLinks.trim("https://example.com/docs.")),"A sentence's full stop is not part of the address");
        check("https://example.com/a".equals(TerminalLinks.trim("https://example.com/a),")),"An unopened closing bracket is not part of the address");
        check("https://example.com/A_(B)".equals(TerminalLinks.trim("https://example.com/A_(B)")),"A bracket opened inside the address stays");
        check("http://www.example.com/x".equals(TerminalLinks.normalize("www.example.com/x")),"www. addresses open over http");
        check("HTTPS://EXAMPLE.COM/A".equals(TerminalLinks.normalize("HTTPS://EXAMPLE.COM/A")),"Upper-case host text is still an address");
        for (String refused:List.of("","www.x","https://","https://user:secret@example.com/","ftp://example.com/file","file:///C:/Windows/notepad.exe",
                "javascript:alert(1)","mailto:someone@example.com","https://exa mple.com","http://"+"a".repeat(2100)+".com"))
            check(TerminalLinks.normalize(refused)==null,"Must never be opened: "+refused);
    }

    private static void screenText() {
        Charset ebcdic=Charset.forName("Cp037");
        var host=new ByteArrayOutputStream();
        command(host,4,0x40,4,0x11,0,8);
        at(host,1,1,0x22,"Manual: https://example.com/docs. Or (www.ibm.com/support) today");
        at(host,2,1,0x27,"https://hidden.example.com");
        field(host,4,1,40,0x40,0x20);
        command(host,0x11,4,2);
        host.writeBytes("https://typed.example.com".getBytes(ebcdic));
        at(host,6,1,0x20,"mailto:a@b.com user@www.example.com xhttps://no.example.com");
        at(host,8,1,0x20,"ftp://files.example.com file:///C:/Windows/notepad.exe");
        at(host,7,1,0x20,"HTTPS://UPPER.EXAMPLE.COM/A_(B) www.x https://u:p@evil.example.com");
        at(host,9,60,0x20,"https://example.com/wraps");
        command(host,4,0x42,0,0);
        var session=new Session5250("synthetic links","37",new ByteArrayOutputStream(),detail -> { throw new AssertionError(detail); });
        check(session.accept(gds(3,host.toByteArray())),"Fixture did not decode");
        Screen5250 screen=session.getScreen();
        char[] text=plane(screen,PLANE_TEXT);
        check(new String(text).contains("https://typed.example.com") ,"The typed sample must be on the screen");
        var found=TerminalLinks.find(screen,text,plane(screen,PLANE_EXTENDED),plane(screen,PLANE_IS_ATTR_PLACE),plane(screen,PLANE_COLOR));
        List<String> urls=found.stream().map(TerminalLinks.Link::url).toList();
        check(urls.equals(List.of("https://example.com/docs","http://www.ibm.com/support","HTTPS://UPPER.EXAMPLE.COM/A_(B)","https://example.com/")),
                "Only visible, protected http(s) addresses are links, and one never runs on to the next row: "+urls);
        var first=found.getFirst();
        check(new String(text,first.start(),first.length()).equals("https://example.com/docs") && !first.contains(first.start()+first.length()),
                "The link covers exactly its own cells");
    }

    private static Point2D cell(SessionPane pane,String text,int offset) throws Exception {
        String[] rows=pane.view().visibleText().split("\\R");
        for (int row=0;row<rows.length;row++) {
            int col=rows[row].indexOf(text);
            if (col<0) continue;
            TerminalView v=pane.view();
            double x=(double)field(v,"originX"),y=(double)field(v,"originY");
            double w=(double)field(v,"baseWidth"),h=(double)field(v,"baseHeight");
            double dx=(double)field(v,"geometryDpiX"),dy=(double)field(v,"geometryDpiY");
            return new Point2D(x+(Math.rint((col+offset)*w)+.5*w)/dx,y+(Math.rint(row*h)+.5*h)/dy);
        }
        throw new AssertionError("Missing screen text "+text);
    }

    private static void mouse(SessionPane pane,EventType<MouseEvent> type,Point2D point) {
        var view=pane.view();
        boolean down=type==MouseEvent.MOUSE_PRESSED || type==MouseEvent.MOUSE_DRAGGED;
        var hit=new PickResult(view,new Point3D(point.getX(),point.getY(),0),0);
        var event=new MouseEvent(view,view,type,point.getX(),point.getY(),0,0,
                type==MouseEvent.MOUSE_MOVED ? MouseButton.NONE : MouseButton.PRIMARY,1,
                false,false,false,false,down,false,false,false,false,type!=MouseEvent.MOUSE_DRAGGED,hit);
        if (type==MouseEvent.MOUSE_MOVED) view.getOnMouseMoved().handle(event.copyFor(view,view));
        else Event.fireEvent(view,event);
    }

    private static void click(SessionPane pane,Point2D point) {
        mouse(pane,MouseEvent.MOUSE_PRESSED,point);
        mouse(pane,MouseEvent.MOUSE_RELEASED,point);
    }

    private static void focus(Workspace workspace,SessionPane pane) {
        workspace.activate(pane);
        pane.view().requestFocus();
        layout(workspace);
        pane.view().forceSurfaceRender();
    }

    public static void main(String[] args) throws Exception {
        Ui.install();
        var closed=new CountDownLatch(1);
        List<URI> opened=new ArrayList<>();
        TerminalLinks.opener=(uri,failed) -> opened.add(uri);
        Path root=Files.createTempDirectory(Path.of("build"),"terminal-links-");
        try (DemoHost host=new DemoHost()) {
            addresses();
            fxRun(TerminalLinksSmoke::screenText);
            StateStore store=new StateStore(root);
            var state=Main.demoState(host.port());
            check(state.clickableLinks() && store.load().clickableLinks(),"Opening web links must be on unless it is turned off");
            Workspace w=fx(() -> {
                var workspace=new Workspace(store,state,Path.of("scripts","credential-store.ps1"),true);
                workspace.onClosed(closed::countDown);
                layout(workspace);
                workspace.connectAll();
                return workspace;
            });
            try {
                var panes=fx(w::sessionPanes);
                var first=panes.getFirst();
                var second=panes.get(1);
                String address="https://github.com/tsafago/Fish";
                await(() -> panes.stream().allMatch(SessionPane::connected) && first.view().visibleText().contains(address),"Demo panes did not open");
                fx(() -> {
                    focus(w,first);
                    Point2D inside=cell(first,address,6),along=cell(first,address,20),outside=cell(first,"Main Menu",2);
                    mouse(first,MouseEvent.MOUSE_MOVED,inside);
                    check(field(first.view(),"hoveredLink")!=null,"Pointing at an address marks it as a link");
                    String evidence=System.getProperty("fish.links.evidence");
                    if (evidence!=null) {
                        // What the pointer sees: the address underlined, at twice the size.
                        Path directory=Files.createDirectories(Path.of(evidence));
                        java.awt.image.BufferedImage image=first.view().paintToImage(2.0);
                        int top=Math.max(0,(int)(inside.getY()*2)-44);
                        javax.imageio.ImageIO.write(image.getSubimage(0,top,Math.min(image.getWidth(),1200),Math.min(88,image.getHeight()-top)),
                                "png",directory.resolve("terminal-link-under-pointer.png").toFile());
                    }
                    mouse(first,MouseEvent.MOUSE_MOVED,outside);
                    check(field(first.view(),"hoveredLink")==null,"Leaving the address clears the mark");
                    click(first,outside);
                    check(opened.isEmpty(),"A click elsewhere opens nothing");
                    // That click moved the host cursor; the next frame is drawn before anyone can click again.
                    first.view().forceSurfaceRender();
                    check(field(first.view(),"rendered")!=null,"The fixture needs a drawn frame to click on");
                    mouse(first,MouseEvent.MOUSE_PRESSED,inside);
                    mouse(first,MouseEvent.MOUSE_DRAGGED,along);
                    mouse(first,MouseEvent.MOUSE_RELEASED,along);
                    check(opened.isEmpty() && !first.view().visibleText().contains("Main Menu"),"Dragging across an address selects text; it does not open it");
                    first.view().forceSurfaceRender();
                    click(first,inside);
                    check(opened.equals(List.of(URI.create(address))),"One click opens exactly the address under the pointer: "+opened);
                    check(host.requestCount()==0,"Opening a link sends nothing to the host");
                    opened.clear();
                    // The first click in a pane that was not in use only brings it forward.
                    focus(w,second);
                    click(first,inside);
                    check(opened.isEmpty() && w.active()==first,"The click that focuses a pane does not also follow a link");
                    first.view().forceSurfaceRender();
                    click(first,inside);
                    check(opened.size()==1,"The next click does");
                    opened.clear();
                    return null;
                });
                CheckBox setting=fx(() -> {
                    w.preferences("General");
                    var box=(CheckBox)w.tutorialPreferences().dialog().getScene().lookup("#prefs-clickable-links");
                    check(box!=null && box.isSelected(),"The setting is in General and starts on");
                    box.fire();
                    check(!w.clickableLinks(),"Turning it off applies immediately");
                    return box;
                });
                await(() -> !store.load().clickableLinks(),"Turning links off did not persist");
                check(Files.readString(store.file()).contains("clickableLinks"),"The saved workspace records the choice");
                fx(() -> {
                    focus(w,first);
                    Point2D inside=cell(first,address,6);
                    mouse(first,MouseEvent.MOUSE_MOVED,inside);
                    check(field(first.view(),"hoveredLink")==null,"With the setting off an address is plain text");
                    click(first,inside);
                    check(opened.isEmpty(),"With the setting off a click opens nothing");
                    setting.fire();
                    focus(w,first);
                    click(first,inside);
                    check(opened.size()==1,"Turning it back on restores the click");
                    return null;
                });
                await(() -> store.load().clickableLinks(),"Turning links on did not persist");
                await(() -> !w.tutorialPreferences().saving(),"Settings did not settle");
                fx(() -> { w.tutorialPreferences().forceDispose(); return null; });
            } finally {
                Platform.runLater(() -> w.close(true));
                closed.await(10,TimeUnit.SECONDS);
            }
        } finally {
            closeAllWindows();
            try { deleteTree(root); } catch (java.io.IOException ignored) {}
        }
        System.out.println("Terminal links: detection, refusal of everything but http(s), hover, single click, drag, focus click, and the setting passed.");
        Ui.finishTestRun();
    }
}
