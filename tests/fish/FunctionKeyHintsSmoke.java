package fish.ui;

import fish.Main;
import fish.demo.DemoHost;
import fish.model.AppTheme;
import fish.model.StateStore;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.event.EventType;
import javafx.geometry.Point2D;
import javafx.geometry.Point3D;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Menu;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.PickResult;
import javax.imageio.ImageIO;
import org.tn5250j.Session5250;
import org.tn5250j.framework.tn5250.Screen5250;
import org.tn5250j.framework.tn5250.ScreenOIA;
import static fish.demo.DemoScreens.*;
import static fish.ui.FxTestSupport.*;
import static org.tn5250j.TN5250jConstants.*;

public final class FunctionKeyHintsSmoke {
    private static void check(boolean passed,String detail) {
        if (!passed) throw new AssertionError(detail);
    }

    private static char[] plane(Screen5250 screen,int id) {
        char[] result=new char[screen.getScreenLength()+1];
        screen.GetScreen(result,result.length,id);
        return result;
    }

    private static void parse() {
        var host=new ByteArrayOutputStream();
        command(host,4,0x40,4,0x11,0,8);
        at(host,1,1,0x22,"F1 F18 = Review F22 F24=Menu F9-reset F12=Done");
        at(host,2,1,0x20,"F2134 F123 F1BL F0 F25 XF18 3F24 _F1 F07 F12_");
        at(host,3,1,0x27,"F8=Hidden");
        field(host,4,1,10,0x40,0x20);
        command(host,0x11,4,2);
        host.writeBytes("F7=Input".getBytes(java.nio.charset.Charset.forName("Cp037")));
        field(host,5,1,10,0x60,0x20);
        command(host,0x11,5,2);
        host.writeBytes("F10=Bypass".getBytes(java.nio.charset.Charset.forName("Cp037")));
        at(host,6,77,0x20,"F20");
        at(host,7,79,0x20,"F");
        at(host,8,1,0x20,"2");
        at(host,9,1,0x20,"F3-F4");
        command(host,4,0x42,0,0);
        var session=new Session5250("synthetic labels","37",new ByteArrayOutputStream(),detail -> {
            throw new AssertionError(detail);
        });
        check(session.accept(gds(3,host.toByteArray())),"Fixture did not decode");
        var screen=session.getScreen();
        var text=plane(screen,PLANE_TEXT);
        check(new String(text,241,8).equals("F7=Input"),"Editable sample must be present in the text plane");
        var found=FunctionKeyHints.find(screen,text,plane(screen,PLANE_EXTENDED),plane(screen,PLANE_IS_ATTR_PLACE));
        check(found.stream().map(t -> t.key().name()).toList()
                .equals(List.of("PF1","PF18","PF22","PF24","PF9","PF12","PF10","PF20","PF3","PF4")),"Unexpected targets: "+found);
        var last=found.get(7);
        check(last.start()+last.length()==6*80 && !last.contains(6*80),"Hit bounds must end at the row edge");
        check(!found.get(8).contains(found.get(9).start()-1) && !found.get(9).contains(found.get(9).start()-1),
                "The separator must not be part of either target");
        check(new String(text,found.get(1).start(),found.get(1).length()).equals("F18 = Review"),
                "A spaced caption should be clickable without taking the next key");
        check(found.get(2).padLeft() && found.get(2).padRight() && found.get(3).length()=="F24=Menu".length(),
                "Standalone keys get blank-cell padding and explicit captions get wider targets");
    }

    private static Point2D point(SessionPane pane,int row,int col,double insideX,double insideY) throws Exception {
        TerminalView v=pane.view();
        double x=(double)field(v,"originX"),y=(double)field(v,"originY");
        double w=(double)field(v,"baseWidth"),h=(double)field(v,"baseHeight");
        double dx=(double)field(v,"geometryDpiX"),dy=(double)field(v,"geometryDpiY");
        return new Point2D(x+(Math.rint(col*w)+insideX*(Math.rint((col+1)*w)-Math.rint(col*w)))/dx,
                y+(Math.rint(row*h)+insideY*(Math.rint((row+1)*h)-Math.rint(row*h)))/dy);
    }

    private static void capInsets() {
        for (double cell: new double[]{18,18.625,7.25}) {
            for (boolean outerGap: new boolean[]{false,true}) {
                int left=3,leftEnd=left+7,right=leftEnd+1,rightEnd=right+9;
                var f3=new FunctionKeyHints.Target(left,7,org.tn5250j.keyboard.KeyMnemonic.PF3,false,outerGap,true);
                var f4=new FunctionKeyHints.Target(right,9,org.tn5250j.keyboard.KeyMnemonic.PF4,false,true,outerGap);
                var a=TerminalView.functionKeyCap(f3,80,cell);
                var b=TerminalView.functionKeyCap(f4,80,cell);
                check(Math.rint(left*cell)-a.x==a.x+a.width-Math.rint(leftEnd*cell)
                                && Math.rint(right*cell)-b.x==b.x+b.width-Math.rint(rightEnd*cell),
                        "Adjacent F3/F4 caps have uneven insets at cell width "+cell);
                check(a.x+a.width<b.x,"Neighboring caps share clickable pixels");
                // Every character keeps its own cell, so equal side padding means the cap reaches the same
                // distance past the label's cells for a short key and a long one.
                var lone=new FunctionKeyHints.Target(40,3,org.tn5250j.keyboard.KeyMnemonic.PF22,false,true,true);
                var wide=new FunctionKeyHints.Target(50,29,org.tn5250j.keyboard.KeyMnemonic.PF10,false,true,true);
                var loneCap=TerminalView.functionKeyCap(lone,80,cell);
                var wideCap=TerminalView.functionKeyCap(wide,80,cell);
                double shortPad=Math.rint(40*cell)-loneCap.x,longPad=Math.rint(50*cell)-wideCap.x;
                check(shortPad==longPad && shortPad>=3 && shortPad==TerminalView.functionKeyPadding(cell)
                                && loneCap.x+loneCap.width-Math.rint(43*cell)==shortPad && wideCap.x+wideCap.width-Math.rint(79*cell)==longPad,
                        "Short and long keys need the same side padding at cell width "+cell+": "+shortPad+" vs "+longPad);
                // Keys two cells apart keep more than a cell between their caps.
                var next=new FunctionKeyHints.Target(45,3,org.tn5250j.keyboard.KeyMnemonic.PF23,false,true,true);
                check(TerminalView.functionKeyCap(next,80,cell).x-(loneCap.x+loneCap.width)>cell,
                        "Keys the host put two cells apart must stay clearly separate at cell width "+cell);
            }
        }
    }

    private static Point2D hint(SessionPane pane,String hint,double x,double y) throws Exception {
        String keys=pane.view().visibleText().split("\\R")[21];
        int col=keys.indexOf(hint);
        check(col>=0,"Missing label "+hint);
        return point(pane,21,col,x,y);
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
        pane.view().functionKeyAvailabilityChanged(); // This fixture's Stage is not shown.
        layout(workspace);
        pane.view().forceSurfaceRender();
    }

    private static void waitForReply(DemoHost host,SessionPane pane,int count,String key,String aid) throws Exception {
        await(() -> pane.functionKeyClickReady() && pane.view().visibleText().contains(
                "Host received P"+key+" - independent session request "+count+" (AID "+aid+")"),
                5,"Expected "+key+" as AID "+aid+" once; total received: "+host.requestCount());
        check(host.requestCount()==count,"Unexpected number of AIDs: "+host.requestCount());
    }

    private static void evidence(SessionPane pane,BufferedImage image,String name,double scale) throws Exception {
        String output=System.getProperty("fish.hints.evidence");
        if (output==null) return;
        Path directory=Files.createDirectories(Path.of(output));
        int y=(int)Math.floor(point(pane,19,0,0,0).getY()*scale);
        ImageIO.write(image.getSubimage(0,y,image.getWidth(),Math.min(image.getHeight()-y,
                (int)Math.ceil(point(pane,23,0,0,1).getY()*scale)-y+8)),"png",directory.resolve(name+".png").toFile());
    }

    public static void main(String[] args) throws Exception {
        Ui.install();
        var closed=new CountDownLatch(1);
        Path root=Files.createTempDirectory(Path.of("build"),"function-keys-");
        try (DemoHost host=new DemoHost()) {
            fxRun(FunctionKeyHintsSmoke::parse);
            capInsets();
            StateStore store=new StateStore(root);
            var state=Main.demoState(host.port());
            check(state.clickableFunctionKeys() && store.load().clickableFunctionKeys() && StateStore.Options.defaults().clickableFunctionKeys(),
                    "Setting must default on, for the demo and for a workspace that has never been saved");
            check(!StateStore.properties(state).containsKey("clickableFunctionKeys"),"The default is not written to the file");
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
                await(() -> panes.stream().allMatch(SessionPane::connected) && first.view().visibleText().contains("F18 = Review")
                                && second.view().visibleText().contains("Information Assistant"),
                        "Demo panes did not open");
                CheckBox setting=fx(() -> {
                    focus(w,first);
                    w.preferences("General");
                    var box=(CheckBox)w.tutorialPreferences().dialog().getScene().lookup("#prefs-clickable-function-keys");
                    check(box!=null && box.isSelected() && w.clickableFunctionKeys(),"General setting must be visible and default on");
                    box.fire();
                    check(!w.clickableFunctionKeys(),"Turning the setting off did not apply immediately");
                    click(first,hint(first,"F1=",0.5,0.5));
                    return box;
                });
                // Off is now the choice that differs from the default, so it is the one written down and read back.
                await(() -> !store.load().clickableFunctionKeys()
                        && "false".equals(StateStore.readProperties(store.file()).getProperty("clickableFunctionKeys")),
                        "An explicit opt-out did not persist as clickableFunctionKeys=false");
                check(host.requestCount()==0,"Disabled mouse click sent an AID");
                fx(() -> {
                    setting.fire();
                    check(w.clickableFunctionKeys(),"Turning the setting back on did not apply immediately");
                    return null;
                });
                await(() -> store.load().clickableFunctionKeys()
                        && !StateStore.readProperties(store.file()).containsKey("clickableFunctionKeys"),"Opt-in did not persist");
                fx(() -> {
                    focus(w,first);
                    click(second,hint(second,"Assistant",0.5,0.5));
                    check(w.active()==second,"Inactive pane click should focus the pane");
                    return null;
                });
                check(host.requestCount()==0,"An inactive pane transmitted an AID");
                fx(() -> {
                    focus(w,first);
                    var start=hint(first,"F1=",0.5,0.5);
                    mouse(first,MouseEvent.MOUSE_PRESSED,start);
                    mouse(first,MouseEvent.MOUSE_DRAGGED,hint(first,"F6=",0.5,0.5));
                    mouse(first,MouseEvent.MOUSE_RELEASED,start);
                    check((int)field(first.view(),"anchor")>=0,"Dragging a label did not select text");
                    first.view().resetSelection();
                    mouse(first,MouseEvent.MOUSE_PRESSED,start);
                    first.view().screenChanged();
                    first.view().forceSurfaceRender();
                    mouse(first,MouseEvent.MOUSE_RELEASED,start);
                    mouse(first,MouseEvent.MOUSE_PRESSED,start);
                    focus(w,second);
                    focus(w,first);
                    mouse(first,MouseEvent.MOUSE_RELEASED,start);
                    first.screen().getOIA().setInputInhibited(ScreenOIA.INPUTINHIBITED_SYSTEM_WAIT,ScreenOIA.OIA_LEVEL_INPUT_INHIBITED);
                    click(first,start);
                    first.screen().getOIA().setInputInhibited(ScreenOIA.INPUTINHIBITED_NOTINHIBITED,0);
                    mouse(first,MouseEvent.MOUSE_PRESSED,start);
                    var menu=(Menu)field(w,"insertsMenu");
                    menu.show();
                    check(menu.isShowing(),"Inserts menu fixture did not open");
                    menu.hide();
                    mouse(first,MouseEvent.MOUSE_RELEASED,start);
                    mouse(first,MouseEvent.MOUSE_PRESSED,start);
                    String kiosk=System.getProperty("fish.test.kiosk");
                    try {
                        System.setProperty("fish.test.kiosk","true");
                        mouse(first,MouseEvent.MOUSE_RELEASED,start);
                    } finally {
                        if (kiosk==null) System.clearProperty("fish.test.kiosk");
                        else System.setProperty("fish.test.kiosk",kiosk);
                    }
                    return null;
                });
                check(host.requestCount()==0,"A guarded mouse gesture sent an AID");
                String[] labels={"Help","Review","F22","Menu"},keys={"F1","F18","F22","F24"},aids={"31","B6","BA","BC"};
                for (int i=0;i<keys.length;i++) {
                    final int index=i;
                    fx(() -> {
                        focus(w,first);
                        int before=first.screen().getCurrentPos();
                        Point2D target=index==2
                                ? point(first,21,first.view().visibleText().split("\\R")[21].indexOf("F22")-1,.88,.5)
                                : hint(first,labels[index],index%2==0 ? .05 : .95,index%2==0 ? .05 : .95);
                        click(first,target);
                        check(first.screen().getCurrentPos()==before,"Function key click moved the cursor");
                        if (index==0) click(first,hint(first,"F18",.5,.5));
                        return null;
                    });
                    waitForReply(host,first,i+1,keys[i],aids[i]);
                }
                for (AppTheme theme:List.of(AppTheme.Charcoal,AppTheme.Light)) {
                    fx(() -> {
                        w.applyTheme(theme);
                        Ui.setScaleOverride(1.25);
                        first.view().setRelativeZoom(1.175,false);
                        focus(w,first);
                        mouse(first,MouseEvent.MOUSE_MOVED,point(first,20,0,.5,.5));
                        BufferedImage normal=first.view().paintToImage(1.25);
                        int label=TerminalView.visibleText(first.screen(),-1,-1).split("\\R")[21].indexOf("F22");
                        var cap=first.view().functionKeyBounds(21*first.screen().getColumns()+label+1);
                        int x=(int)Math.round(cap.getCenterX()*1.25),y=(int)Math.round(cap.getMinY()*1.25);
                        int border=normal.getRGB(x,y),face=normal.getRGB(x,y+1);
                        check(HostPalette.contrastRatio(border,face)>=3,"Default label border must be at least 3:1 against its face: "
                                +Integer.toHexString(border)+"/"+Integer.toHexString(face)+" @"+x+","+y
                                +" ("+theme+", ready="+field(first.view(),"functionKeysReady")+", pane="+first.functionKeyClickReady()+")");
                        check(face!=normal.getRGB(x,y-1),"Default label needs a visible fill and a gap above it");
                        var f22=hint(first,"F22",.5,.5);
                        mouse(first,MouseEvent.MOUSE_MOVED,f22);
                        BufferedImage hovered=first.view().paintToImage(1.25);
                        check(first.view().getCursor()==javafx.scene.Cursor.HAND,"Fractional DPI hover missed the target");
                        check(!Arrays.equals(normal.getRGB(0,0,normal.getWidth(),normal.getHeight(),null,0,normal.getWidth()),
                                hovered.getRGB(0,0,hovered.getWidth(),hovered.getHeight(),null,0,hovered.getWidth())),
                                "Hover cue did not render");
                        // A selection passes behind a key, which keeps its cap, and the box has lightly rounded corners.
                        mouse(first,MouseEvent.MOUSE_MOVED,point(first,20,0,.5,.5));
                        int columns=first.screen().getColumns();
                        first.view().setSelectionRange(17*columns+3,21*columns+label+8);
                        BufferedImage selected=first.view().paintToImage(1.25);
                        check(selected.getRGB(x,y)==border && selected.getRGB(x,y+1)!=face
                                        && HostPalette.contrastRatio(selected.getRGB(x,y),selected.getRGB(x,y+1))>=1.6,
                                "A selected function key keeps its border, over the selection color ("+theme+"): "
                                        +Integer.toHexString(selected.getRGB(x,y))+"/"+Integer.toHexString(border)+" over "
                                        +Integer.toHexString(selected.getRGB(x,y+1))+"/"+Integer.toHexString(face));
                        Point2D corner=point(first,17,3,0,0);
                        int cx=(int)Math.round(corner.getX()*1.25),cy=(int)Math.round(corner.getY()*1.25);
                        int top=cy-3,left=cx-3;
                        while (top<cy+3 && selected.getRGB(cx+12,top)==normal.getRGB(cx+12,top)) top++;
                        while (left<cx+3 && selected.getRGB(left,cy+12)==normal.getRGB(left,cy+12)) left++;
                        int outline=selected.getRGB(cx+12,top);
                        check(selected.getRGB(left,cy+12)==outline && selected.getRGB(left,top)!=outline
                                        && selected.getRGB(left+6,top)==outline && selected.getRGB(left,top+6)==outline,
                                "The selection box has an outline with a lightly rounded corner ("+theme+") @"+left+","+top);
                        first.view().resetSelection();
                        focus(w,second);
                        second.view().setRelativeZoom(1.175,false);
                        second.view().forceSurfaceRender();
                        if (theme==AppTheme.Charcoal)
                            evidence(second,second.view().paintToImage(1.25),"function-keys-alignment-fractional",1.25);
                        second.view().setRelativeZoom(1.0,false);
                        second.view().forceSurfaceRender();
                        evidence(second,second.view().paintToImage(1.25),
                                theme==AppTheme.Light ? "function-keys-long-light" : "function-keys-long-dark",1.25);
                        return null;
                    });
                }
                fx(() -> {
                    String[] legend=second.view().visibleText().split("\\R");
                    int last=legend[20].indexOf("messages")+"messages".length()-1;
                    click(second,point(second,20,last,.90,.5));
                    return null;
                });
                await(() -> second.functionKeyClickReady() && second.view().visibleText().contains("PF10 - independent session request 1 (AID 3A)"),
                        "End of F10 caption must send PF10 exactly once");
                fx(() -> {
                    focus(w,second);
                    int last=second.view().visibleText().split("\\R")[21].indexOf("Assistant")+"Assistant".length()-1;
                    click(second,point(second,21,last,.9,.5));
                    return null;
                });
                await(() -> second.functionKeyClickReady() && second.view().visibleText().contains("PF13 - independent session request 2 (AID B1)"),
                        "End of F13 caption must send PF13 without overlapping F24");
                check(host.requestCount()==6,"Long captions did not each send exactly one AID");
                fx(() -> {
                    setting.fire();
                    check(!w.clickableFunctionKeys(),"Opt-out did not apply immediately");
                    click(first,hint(first,"F22",.5,.5));
                    return null;
                });
                await(() -> !store.load().clickableFunctionKeys(),"Opt-out did not persist");
                check(host.requestCount()==6 && host.failures().isEmpty(),"Unexpected wire traffic or synthetic host failure");
            } finally {
                fxRun(() -> w.close(false));
                check(closed.await(5,TimeUnit.SECONDS),"Test workspace did not close");
            }
        } finally {
            Ui.setScaleOverride(0);
            Platform.exit();
        }
        System.out.println("Clickable function-key labels passed parsing, settings, rendering and synthetic host AIDs.");
    }
}
