package fish.ui;

import fish.Main;
import fish.demo.DemoHost;
import fish.demo.DemoScreens;
import fish.model.AppTheme;
import fish.model.Profile;
import fish.model.StateStore;
import fish.net.TelnetCodec;
import java.io.ByteArrayOutputStream;
import java.net.*;
import java.nio.charset.Charset;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javafx.animation.PauseTransition;
import javafx.event.Event;
import javafx.event.EventType;
import javafx.geometry.Point2D;
import javafx.geometry.Point3D;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Menu;
import javafx.scene.input.*;
import javafx.util.Duration;
import org.tn5250j.framework.tn5250.ScreenOIA;
import org.tn5250j.keyboard.KeyMnemonic;
import static fish.demo.DemoScreens.*;
import static fish.ui.FxTestSupport.*;

/** Real NetworkSession/TN5250J/AID wire path against a synthetic loopback peer. */
public final class StartupQueueNoticeSmoke {
    private static byte[] notice(String change,boolean clear,boolean invite,boolean wide) {
        var out=new ByteArrayOutputStream();
        if (clear) command(out,wide ? new int[]{4,0x20,0} : new int[]{4,0x40});
        command(out,4,0x11,0,8);
        at(out,1,change.equals("off-center") ? 3 : wide ? 53 : 27,0x22,"Display Program Messages");
        String account=wide ? "EXAMPLE9" : "TESTUSER";
        at(out,3,2,0x20,wide ? "Job 654321/EXAMPLE9/DSP98X started on 12/31/25 at 22:41:12 in subsystem QINTER"
                : "Job 123456/TESTUSER/TESTSCREEN started on 01/02/25 at 01:02:03 in subsystem Q");
        at(out,4,2,0x20,"Message queue "+(change.equals("account") ? "OTHER" : account)+" is allocated to another job.");
        if (change.equals("mixed")) at(out,5,2,0x20,"Actual program message; leave this on screen.");
        if (change.equals("editable")) field(out,5,2,4,0x40,0x24);
        if (change.equals("protected")) field(out,5,2,4,0x60,0x24);
        if (change.equals("modified")) field(out,5,2,4,0x68,0x24);
        if (change.equals("hidden")) at(out,5,2,0x27,"Extra hidden message");
        at(out,change.equals("early-prompt") ? 6 : wide ? 22 : 19,2,0x3a,"Press Enter to continue.");
        at(out,wide ? 26 : 23,2,0x3a,"F3=Exit   F12=Cancel");
        if (invite) command(out,4,0x42,0,0);
        return gds(invite ? 3 : 2,out.toByteArray());
    }

    private static byte[] read(int opcode,int command) {
        return gds(opcode,new byte[]{4,(byte)command,0,0});
    }

    private static void send(Socket peer,byte[]... records) throws Exception {
        for (byte[] bytes:records) peer.getOutputStream().write(TelnetCodec.frame(bytes));
        peer.getOutputStream().flush();
    }
    private static void expectEnter(Socket peer) throws Exception {
        peer.setSoTimeout(3500);
        byte[] record=DemoHost.clientRecord(peer.getInputStream());
        if (record.length!=13 || (record[12]&255)!=0xf1) throw new AssertionError("Expected exactly an input-free Enter AID");
    }
    private static void noEnter(Socket peer) throws Exception {
        peer.setSoTimeout(750);
        try { DemoHost.clientRecord(peer.getInputStream()); throw new AssertionError("Unexpected client record"); }
        catch (SocketTimeoutException expected) {}
    }
    private static boolean pending(SessionPane pane) throws Exception {
        return (boolean)field(pane,"startupNoticePending");
    }
    private static Socket connect(ServerSocket listener,SessionPane pane,boolean again) throws Exception {
        fxRun(again ? pane::reconnect : pane::connect);
        Socket peer=listener.accept();
        peer.getOutputStream().write(new byte[]{(byte)255,(byte)253,39,
                (byte)255,(byte)250,39,1,0,3,(byte)255,(byte)240});
        peer.getOutputStream().flush();
        return peer;
    }

    private static void migration(Path root) throws Exception {
        try (StateStore store=new StateStore(root)) {
            var demo=Main.demoState(23);
            var profiles=new ArrayList<>(demo.profiles());
            UUID id=profiles.getFirst().id();
            UUID linked=profiles.get(1).id();
            profiles.set(0,new Profile(id,"Retired","127.0.0.1",23,"","TESTUSER",true,true,"37","Phosphor","None",1,Map.of(),""));
            profiles.set(1,new Profile(linked,"Linked","127.0.0.1",23,"","",false,false,"37","Phosphor","None",1,Map.of(),"",id));
            profiles.set(2,new Profile(profiles.get(2).id(),"Plain","127.0.0.1",23,"","TESTPLAIN",true,true,"37","Phosphor","None",1,Map.of(),""));
            profiles.add(new Profile(new UUID(0,4),"Kerberos","host.example",23,"","",false,false,"37","Phosphor","None",
                    1,Map.of(),"",null,Profile.Authentication.KERBEROS,"host.example"));
            var original=new StateStore.State(profiles,demo.layout(),1500,900);
            var props=StateStore.properties(original);
            String prefix="profile."+id+".";
            props.setProperty(prefix+"authentication","PASSWORD_SHA1");
            try (var out=Files.newOutputStream(store.file())) {
                props.storeToXML(out,"Synthetic retired preview workspace");
            }
            var migrated=store.load();
            var profile=migrated.profiles().getFirst();
            var inherited=Profile.effective(migrated.profiles().get(1),migrated.profiles());
            if (!profile.id().equals(id) || profile.authentication()!=Profile.Authentication.PASSWORD
                    || profile.automaticSignOn() || !profile.rememberPassword()
                    || !profile.credentialTarget().equals(original.profiles().getFirst().credentialTarget())
                    || profile.environment(new char[]{'X'}).containsKey("IBMSUBSPW")
                    || inherited.automaticSignOn() || inherited.environment(new char[]{'X'}).containsKey("IBMSUBSPW")
                    || !migrated.profiles().subList(1,migrated.profiles().size()).equals(original.profiles().subList(1,original.profiles().size())))
                throw new AssertionError("Retired preview sign-in must never send a raw password or change other profiles");
            store.save(migrated);
            if (!store.load().profiles().equals(migrated.profiles())) throw new AssertionError("Migrated login did not round-trip");
        }
    }

    public static void main(String[] args) throws Exception {
        Ui.install();
        boolean diagnose=Boolean.getBoolean(Main.NOTICE_DIAGNOSTICS_PROPERTY);
        Path root=Files.createTempDirectory(Path.of("build"),"queue-notice-");
        CountDownLatch closed=new CountDownLatch(1);
        try (ServerSocket server=new ServerSocket(0,8,InetAddress.getByName("127.0.0.1"))) {
            server.setSoTimeout(3500);
            migration(root.resolve("migration"));
            StateStore store=new StateStore(root.resolve("settings"));
            Workspace w=fx(() -> {
                var window=new Workspace(store,Main.demoState(server.getLocalPort()),Path.of("scripts","credential-store.ps1"),false);
                window.onClosed(closed::countDown);
                layout(window);
                return window;
            });
            try {
                if (fx(() -> ((Menu)field(w,"helpMenu")).getItems().stream()
                        .anyMatch(item -> "Startup notice diagnostic...".equals(item.getText())))!=diagnose)
                    throw new AssertionError("Diagnostic menu must be opt-in");
                var panes=fx(() -> w.sessionPanes().stream().toList());
                SessionPane first=panes.get(0),second=panes.get(1);
                if (java.util.Arrays.asList(args).contains("--host-wait-only")) {
                    systemTheme(w,store);
                    hostWait(server,first,second);
                    return;
                }
                if (java.util.Arrays.asList(args).contains("--overlay-paste-only")) {
                    overlayPaste(w,store,server,first);
                    return;
                }
                if (java.util.Arrays.asList(args).contains("--typing-reset-only")) {
                    try (Socket a=connect(server,first,false); Socket b=connect(server,second,false)) {
                        operatorReset(w,store,first,second,a,b);
                    }
                    return;
                }
                if (java.util.Arrays.asList(args).contains("--terminal-input-only")) {
                    terminalInput(w,store,server,first,second);
                    return;
                }
                if (java.util.Arrays.asList(args).contains("--aid-error-only")) {
                    aidErrorRecovery(w,server,first);
                    return;
                }
                byte[] exact=notice("",true,true,false);
                try (Socket a=connect(server,first,false); Socket b=connect(server,second,false)) {
                    for (String change:new String[]{"mixed","editable","modified","hidden","account","off-center","early-prompt"}) {
                        send(a,notice(change,true,true,false));
                        noEnter(a);
                    }
                    send(a,exact,DemoScreens.screen(1,false,"Another screen"));
                    noEnter(a);
                    send(a,exact,exact);
                    expectEnter(a);
                    send(a,exact);
                    noEnter(a);
                    send(b,notice("",true,true,true));
                    expectEnter(b);
                    noEnter(b);
                    operatorReset(w,store,first,second,a,b);
                }
                try (Socket a=connect(server,first,true)) {
                    // This host writes the exact screen without issuing Clear Unit, then reads it.
                    send(a,notice("",false,false,false));
                    noEnter(a);
                    send(a,read(3,0x52),gds(11,new byte[0]));
                    expectEnter(a);
                    assertDiagnostic(first,"automatic Enter sent",0);
                    send(a,exact);
                    noEnter(a);
                }
                try (Socket a=connect(server,first,true)) {
                    send(a,notice("protected",true,false,false),read(2,0x42),gds(12,new byte[0]));
                    noEnter(a);
                    assertDiagnostic(first,"waiting for a host invite record",1);
                    send(a,gds(1,new byte[0]));
                    expectEnter(a);
                }
                try (Socket a=connect(server,first,true)) {
                    send(a,DemoScreens.screen(1,false,"Another screen"));
                    noEnter(a);
                    send(a,notice("",true,false,false));
                    noEnter(a);
                    assertDiagnostic(first,"waiting for a host input-read record",0);
                    // A plain repaint cannot inherit an old read; an explicit invite alone isn't a read either.
                    send(a,gds(1,new byte[0]));
                    noEnter(a);
                    send(a,read(2,0x52));
                    expectEnter(a);
                }
                try (Socket a=connect(server,first,true)) {
                    send(a,exact);
                    await(() -> {
                        if (!pending(first)) return false;
                        if (!first.send(KeyMnemonic.ENTER)) throw new AssertionError("Manual Enter was not accepted");
                        return true;
                    },"Manual Enter missed the quiet interval");
                    expectEnter(a);
                    send(a,exact);
                    noEnter(a);
                }
                try (Socket a=connect(server,first,true)) {
                    send(a,exact);
                    await(() -> {
                        if (!pending(first)) return false;
                        first.screen().getOIA().setInputInhibited(1,1);
                        return true;
                    },"Could not inhibit the pending screen");
                    noEnter(a);
                    assertDiagnostic(first,"host input inhibited",0);
                }
                try (Socket a=connect(server,first,true)) {
                    var setting=fx(() -> {
                        w.preferences("General");
                        var preferences=w.tutorialPreferences();
                        var check=(CheckBox)preferences.dialog().getScene().lookup("#prefs-skip-queue-notice");
                        if (check==null || !check.isVisible() || !check.isSelected())
                            throw new AssertionError("Expected visible, default-on General setting");
                        return check;
                    });
                    send(a,exact);
                    await(() -> {
                        if (!pending(first)) return false;
                        setting.fire();
                        if (w.skipQueueNotice() || pending(first)) throw new AssertionError("Unchecking did not cancel the pending Enter");
                        return true;
                    },"Could not disable the pending notice");
                    noEnter(a);
                    send(a,exact);
                    noEnter(a);
                    if (!fx(() -> first.connected() && !pending(first))) throw new AssertionError("Off switch changed the connection or armed an Enter");
                    assertSavedSetting(w,store,false);
                    fxRun(setting::fire);
                    send(a,gds(11,new byte[0]));
                    noEnter(a);
                    send(a,exact);
                    expectEnter(a);
                    assertSavedSetting(w,store,true);
                    fxRun(() -> w.tutorialPreferences().forceDispose());
                }
            } finally {
                fxRun(() -> {
                    if (w.tutorialPreferences()!=null) w.tutorialPreferences().forceDispose();
                    w.close(true);
                });
                if (!closed.await(5,TimeUnit.SECONDS)) throw new AssertionError("Workspace did not close");
            }
            try (StateStore reopened=new StateStore(root.resolve("settings"))) {
                if (!reopened.load().autoResetTypingErrors() || !reopened.load().skipQueueNotice())
                    throw new AssertionError("Both input settings must survive closing and reopening the workspace");
            }
        } finally {
            deleteTree(root);
            javafx.application.Platform.exit();
        }
        System.out.println("Startup queue notice passed: no-clear writes, split reads and invites, harmless status, stale-read rejection, safe fields, exact-screen exclusions and one AID per connection.");
    }

    private static byte[] numericDisplay() {
        var out=new ByteArrayOutputStream();
        command(out,4,0x40,4,0x11,0,8);
        at(out,1,1,0x22,"NUMERIC CHECK");
        field(out,4,1,8,0x43,0x24);
        command(out,4,0x42,0,0);
        return gds(3,out.toByteArray());
    }

    private static boolean waitingOverlay(SessionPane pane) {
        return pane.lookup("#host-wait").isVisible();
    }

    private static void systemTheme(Workspace w,StateStore store) throws Exception {
        var empty=store.load();
        if (empty.appTheme()!=AppTheme.System) throw new AssertionError("New workspaces did not default to System");
        fxRun(() -> w.applyTheme(AppTheme.Light));
        if (fx(() -> Ui.theme()!=AppTheme.Light || w.state().appTheme()!=AppTheme.Light))
            throw new AssertionError("Explicit theme did not override the system");
        fxRun(() -> w.applyTheme(AppTheme.System));
        if (fx(() -> w.state().appTheme()!=AppTheme.System
                || Ui.theme()!=AppTheme.System.resolve(javafx.application.Platform.getPreferences().getColorScheme()
                        ==javafx.application.ColorScheme.DARK)))
            throw new AssertionError("System theme was persisted as its resolved palette or did not match the device");
    }

    private static boolean reconnectShown(SessionPane pane) {
        return children((HostWaitOverlay)pane.lookup("#host-wait")).stream().anyMatch(n -> n instanceof javafx.scene.control.Button b
                && "Reconnect".equals(b.getText()) && b.isVisible());
    }

    private static void overlayPaste(Workspace w,StateStore store,ServerSocket server,SessionPane pane) throws Exception {
        var display=new ByteArrayOutputStream();
        command(display,4,0x40,4,0x11,0,8);
        at(display,7,1,0x22,"HEAD");
        field(display,7,6,3,0x40,0x24);
        field(display,7,10,2,0x40,0x27);
        field(display,7,13,3,0x43,0x24);
        command(display,0x11,8,6,0x1d,0x40,0x80,0x24,0,2);
        field(display,8,13,3,0x40,0x24);
        command(display,4,0x42,0,0);
        try (Socket peer=connect(server,pane,false)) {
            send(peer,gds(3,display.toByteArray()));
            await(() -> pane.connected() && pane.screen().getScreenFields().getSize()==5
                    && !pane.screen().getOIA().isKeyBoardLocked(),"Paste fixture did not become ready");
            CheckBox option=fx(() -> {
                var screen=pane.screen();
                var first=screen.getScreenFields().getField(0);
                var hidden=screen.getScreenFields().getField(1);
                var numeric=screen.getScreenFields().getField(2);
                var auto=screen.getScreenFields().getField(3);
                var second=screen.getScreenFields().getField(4);
                if (!auto.isAutoEnter() || !numeric.isNumeric() || !pane.pasteSequentially(""))
                    throw new AssertionError("Invalid paste fixture");
                screen.moveCursor(first.startPos());
                if (!pane.paste("N") || screen.getCharacters()[first.startPos()]!='N')
                    throw new AssertionError("Default typing paste changed");
                w.preferences("General");
                var settings=w.tutorialPreferences();
                var checkbox=(CheckBox)settings.dialog().getScene().lookup("#prefs-acs-style-paste");
                if (checkbox.isSelected() || store.load().acsStylePaste()) throw new AssertionError("Paste option defaults on");
                checkbox.fire();
                ((CheckBox)settings.dialog().getScene().lookup("#prefs-auto-reset-typing-errors")).fire();
                if (!w.acsStylePaste() || !w.autoResetTypingErrors()) throw new AssertionError("Paste settings did not apply immediately");
                char hiddenBefore=screen.getCharacters()[hidden.startPos()],autoBefore=screen.getCharacters()[auto.startPos()];
                screen.setCursor(7,2);
                if (!pane.send(KeyMnemonic.INSERT) || !pane.paste("  ABC\t12\r\nXY")
                        || !screen.getOIA().isInsertMode()) throw new AssertionError("Overlay failed or changed Insert mode");
                var chars=screen.getCharacters();
                if (!new String(chars,6*80+1,4).equals("HEAD") || !new String(chars,first.startPos(),3).equals("ABC")
                        || !new String(chars,numeric.startPos(),2).equals("12") || !new String(chars,second.startPos(),2).equals("XY")
                        || chars[hidden.startPos()]!=hiddenBefore || chars[auto.startPos()]!=autoBefore)
                    throw new AssertionError("Unexpected overlay result: "+new String(chars,6*80,17).replace('\0','_')
                            +" / "+new String(chars,7*80,17).replace('\0','_'));
                screen.setCursor(7,14);
                if (pane.paste("9X7") || pane.recoverableInputError() || screen.getCharacters()[numeric.startPos()]!='9'
                        || screen.getCharacters()[numeric.startPos()+1]!='2')
                    throw new AssertionError("Overlay did not stop at a rejected numeric value");
                screen.setCursor(8,14);
                if (pane.paste("WXYZ") || !new String(screen.getCharacters(),second.startPos(),3).equals("WXY"))
                    throw new AssertionError("Overlay must stop at the active row's end without wrapping");
                screen.getOIA().setInputInhibited(ScreenOIA.INPUTINHIBITED_SYSTEM_WAIT,ScreenOIA.OIA_LEVEL_INPUT_INHIBITED);
                if (pane.paste("Z")) throw new AssertionError("Overlay accepted host-inhibited input");
                screen.getOIA().setInputInhibited(ScreenOIA.INPUTINHIBITED_NOTINHIBITED,0);
                return checkbox;
            });
            await(() -> store.load().acsStylePaste(),"Overlay opt-in did not persist");
            noEnter(peer);
            fxRun(option::fire);
            await(() -> !store.load().acsStylePaste(),"Overlay opt-out did not persist");
        }
            await(() -> !pane.connected(),"Fixture peer did not close");
            if (fx(() -> pane.paste("Z"))) throw new AssertionError("Disconnected pane accepted paste");
            System.out.println("Overlay paste passed: two anchored rows, tabs, overwrite, field restrictions and no AID.");
        }

        private static byte[] keyboardScreen(int row,int opcode,boolean read) {
            return keyboardScreen(row,opcode,read,false);
        }

        private static byte[] keyboardScreen(int row,int opcode,boolean read,boolean numeric) {
            var out=new ByteArrayOutputStream();
            command(out,4,0x40,4,0x11,0,8);
            field(out,row,10,6,numeric ? 0x43 : 0x40,0x24);
            field(out,row,24,6,0x40,0x24);
            at(out,21,3,0x20,"F4=Prompt");
            if (read) command(out,4,0x52,0,0);
            return gds(opcode,out.toByteArray());
        }

        private static void key(SessionPane pane,KeyCode code,boolean ctrl) {
            for (var type : java.util.List.of(KeyEvent.KEY_PRESSED,KeyEvent.KEY_RELEASED))
                Event.fireEvent(pane.view(),new KeyEvent(type,"","",code,false,ctrl,false,false));
        }

        private static void keys(SessionPane pane,String text) {
            for (char ch:text.toCharArray()) {
                KeyCode code=KeyCode.valueOf(String.valueOf(ch));
                Event.fireEvent(pane.view(),new KeyEvent(KeyEvent.KEY_PRESSED,"","",code,false,false,false,false));
                Event.fireEvent(pane.view(),new KeyEvent(KeyEvent.KEY_TYPED,String.valueOf(ch),"",KeyCode.UNDEFINED,false,false,false,false));
                Event.fireEvent(pane.view(),new KeyEvent(KeyEvent.KEY_RELEASED,"","",code,false,false,false,false));
            }
        }

        private static void click(SessionPane pane,Point2D from,Point2D to,int count,boolean modified) {
            mouse(pane,MouseEvent.MOUSE_PRESSED,from,count,modified,true);
            if (!from.equals(to)) mouse(pane,MouseEvent.MOUSE_DRAGGED,to,count,modified,false);
            mouse(pane,MouseEvent.MOUSE_RELEASED,to,count,modified,from.equals(to));
        }

        private static void mouse(SessionPane pane,EventType<MouseEvent> type,Point2D point,int count,boolean modified,boolean still) {
            TerminalView view=pane.view();
            var picked=new PickResult(view,new Point3D(point.getX(),point.getY(),0),0);
            var event=new MouseEvent(view,view,type,point.getX(),point.getY(),0,0,MouseButton.PRIMARY,count,
                    modified,false,false,false,type!=MouseEvent.MOUSE_RELEASED,false,false,false,false,still,picked);
            Event.fireEvent(view,event);
        }

        private static Point2D cell(SessionPane pane,int row,int col) throws Exception {
            TerminalView view=pane.view();
            double x=(double)field(view,"originX"),y=(double)field(view,"originY");
            double w=(double)field(view,"baseWidth"),h=(double)field(view,"baseHeight");
            return new Point2D(x+(col-.5)*w/(double)field(view,"geometryDpiX"),
                    y+(row-.5)*h/(double)field(view,"geometryDpiY"));
        }

        private static byte[] aid(Socket peer,int aid,int row,int col) throws Exception {
            peer.setSoTimeout(3500);
            byte[] record=DemoHost.clientRecord(peer.getInputStream());
            if (record.length<13 || (record[12]&255)!=aid || (record[10]&255)!=row || (record[11]&255)!=col)
                throw new AssertionError("Unexpected AID or cursor: "+java.util.HexFormat.of().formatHex(record));
            return record;
        }

        private static boolean ready(SessionPane pane,int row) {
            return pane.mouseInputReady() && pane.screen().getCurrentRow()==row;
        }

        private static void aidErrorRecovery(Workspace w,ServerSocket server,SessionPane pane) throws Exception {
            try (Socket peer=connect(server,pane,false)) {
                fxRun(() -> {
                    w.terminalGestures(true,true);
                    w.clickableFunctionKeys(true);
                    w.applyShortcuts(Map.of("RESET","ctrl U"));
                    w.activate(pane);
                    pane.view().requestFocus();
                });
                send(peer,keyboardScreen(3,3,true));
                await(() -> ready(pane,3),"Initial display did not become ready");
                var target=fx(() -> {
                    layout(w);
                    pane.view().forceSurfaceRender();
                    return cell(pane,3,25);
                });
                fxRun(() -> {
                    click(pane,target,target,1,false); click(pane,target,target,2,false);
                    key(pane,KeyCode.F2,false);
                    keys(pane,"ZZ"); key(pane,KeyCode.ENTER,false);
                });
                aid(peer,0xf1,3,25);
                noEnter(peer);
                send(peer,keyboardScreen(7,3,true));
                aid(peer,0x32,7,11);
                send(peer,DemoScreens.unavailableFunctionKey(7,25));
                await(() -> pane.recoverableInputError() && pane.resetCalloutBox().isVisible(),"Host error did not show Reset");
                fxRun(() -> key(pane,KeyCode.U,true));
                if (fx(() -> pane.recoverableInputError() || !pane.mouseInputReady()))
                    throw new AssertionError("Reset removed the error but left the AID wait latched");
                noEnter(peer);
                fxRun(() -> {
                    keys(pane,"A");
                    if (pane.screen().getCharacters()[6*80+24]!='A' || pane.screen().getCharacters()[6*80+10]=='Z')
                        throw new AssertionError("Fresh typing did not land at the requested error cursor, or queued input leaked; cursor "
                                +pane.screen().getCurrentRow()+":"+pane.screen().getCurrentCol()
                                +", input error="+pane.recoverableInputError());
                });
                fx(() -> {
                    pane.view().forceSurfaceRender();
                    var hint=cell(pane,21,5);
                    click(pane,hint,hint,1,false);
                    return null;
                });
                aid(peer,0x34,7,26);
                send(peer,keyboardScreen(9,3,true));
                await(() -> ready(pane,9),"Display did not reopen after the function-key click");
                fx(() -> {
                    var clicked=cell(pane,9,25);
                    click(pane,clicked,clicked,1,false); click(pane,clicked,clicked,2,false);
                    return null;
                });
                aid(peer,0xf1,9,25);
                noEnter(peer);
                send(peer,keyboardScreen(11,2,false),gds(1,new byte[0]));
                await(() -> waitingOverlay(pane),3,"Display-only/Invite wait should show loading despite the unlocked OIA");
                fx(() -> {
                    key(pane,KeyCode.U,true);
                    keys(pane,"N");
                    if (pane.mouseInputReady() || pane.doubleClickReady())
                        throw new AssertionError("Reset must not release a genuine host wait");
                    var elapsed=(PauseTransition)field(pane.lookup("#host-wait"),"escalation");
                    elapsed.jumpTo(Duration.seconds(119.8));
                    return null;
                });
                noEnter(peer);
                await(() -> reconnectShown(pane),3,"Genuine wait should offer Reconnect");
                send(peer,read(2,0x52));
                await(() -> ready(pane,11) && pane.screen().getCharacters()[10*80+10]=='N',
                        "Fresh Read must finish the split invitation and resume input");
                noEnter(peer);

                send(peer,gds(4,new byte[]{4,2}));
                peer.setSoTimeout(3500);
                byte[] saved=DemoHost.clientRecord(peer.getInputStream());
                if (saved[9]!=4) throw new AssertionError("Expected Save Screen response");
                fxRun(() -> key(pane,KeyCode.F2,false));
                aid(peer,0x32,11,12);
                var error=new ByteArrayOutputStream();
                command(error,4,0x22,1,40,0x22);
                error.writeBytes("Function key not available.".getBytes(Charset.forName("Cp037")));
                send(peer,gds(2,error.toByteArray()));
                await(pane::recoverableInputError,"Window error code did not enter prehelp");
                fxRun(() -> {
                    key(pane,KeyCode.U,true);
                    if (!ready(pane,11) || pane.screen().getCurrentCol()!=12)
                        throw new AssertionError("Reset after a window error without IC must retain the input cursor");
                    key(pane,KeyCode.F2,false);
                });
                aid(peer,0x32,11,12);
                send(peer,DemoScreens.unavailableFunctionKey(11,12),gds(10,new byte[0]));
                byte[] cancel=DemoHost.clientRecord(peer.getInputStream());
                if (cancel.length!=10 || cancel[9]!=10) throw new AssertionError("Expected Cancel Invite acknowledgment");
                fxRun(() -> {
                    key(pane,KeyCode.U,true);
                    if (pane.recoverableInputError() || pane.mouseInputReady())
                        throw new AssertionError("Reset clears the error but must not undo Cancel Invite");
                    keys(pane,"B"); key(pane,KeyCode.ENTER,false);
                });
                byte[] restored=gds(5,java.util.Arrays.copyOfRange(saved,10,saved.length));
                send(peer,restored,read(2,0x52));
                noEnter(peer);
                send(peer,gds(1,new byte[0]));
                byte[] retried=aid(peer,0xf1,11,13);
                if (!new String(retried,13,retried.length-13,Charset.forName("Cp037")).contains("B"))
                    throw new AssertionError("Restored format did not receive input after the split Read/Invite");
                noEnter(peer);
            }
            System.out.println("Rejected F2 recovered after mapped Reset; typing, PF4 and double-click restored. Wait, Cancel Invite and Restore + split Read/Invite preserved.");
        }

        private static void terminalInput(Workspace w,StateStore store,ServerSocket server,SessionPane pane,SessionPane other) throws Exception {
            var implicit=store.load();
            var old=StateStore.properties(implicit);
            if (old.containsKey("keyboardBuffering") || old.containsKey("doubleClickEnter")
                    || !implicit.keyboardBuffering() || implicit.doubleClickEnter())
                throw new AssertionError("Absent input properties must retain upgrade defaults");
            var explicit=StateStore.properties(implicit.withTerminalInput(false,false,false,true));
            if (!"false".equals(explicit.getProperty("keyboardBuffering")) || !"true".equals(explicit.getProperty("doubleClickEnter")))
                throw new AssertionError("Nondefault input properties must serialize explicitly");

            try (Socket a=connect(server,pane,false); Socket b=connect(server,other,false)) {
                fxRun(() -> { w.activate(pane); pane.view().requestFocus(); });
                send(a,keyboardScreen(3,3,true));
                send(b,keyboardScreen(5,3,true));
                await(() -> ready(pane,3) && other.screen().getCurrentRow()==5,"Input fixtures not ready");
                fxRun(() -> {
                    key(pane,KeyCode.ENTER,false);
                    keys(pane,"AB");
                    key(pane,KeyCode.TAB,false);
                    keys(pane,"CX");
                    key(pane,KeyCode.BACK_SPACE,false);
                    key(pane,KeyCode.ENTER,false);
                    keys(pane,"D");
                    key(pane,KeyCode.F4,false);
                    key(pane,KeyCode.TAB,true);
                    if (w.active()==pane || pane.paste("NO"))
                        throw new AssertionError("App shortcut did not switch panes immediately, or busy paste was accepted");
                    w.activate(other);
                    key(other,KeyCode.ENTER,false);
                });
                aid(a,0xf1,3,11);
                aid(b,0xf1,5,11);
                send(a,keyboardScreen(7,2,false));
                send(b,keyboardScreen(5,3,true));
                noEnter(a); noEnter(b);
                send(a,read(2,0x52));
                noEnter(a);
                send(a,gds(1,new byte[0]));
                byte[] edited=aid(a,0xf1,7,26);
                String fields=new String(edited,13,edited.length-13,Charset.forName("Cp037"));
                if (!fields.contains("AB") || !fields.contains("C") || fields.contains("X") || fields.contains("D"))
                    throw new AssertionError("Buffered edits were not replayed in FIFO order on the next screen: "+fields);
                noEnter(a);
                send(a,keyboardScreen(9,3,true));
                aid(a,0x34,9,12);
                await(() -> pane.screen().getCharacters()[8*80+10]=='D',"Second screen did not receive the remaining text");
                noEnter(a);

                fxRun(() -> {
                    w.activate(pane);
                    keys(pane,"Q"); key(pane,KeyCode.ENTER,false);
                    w.preferences("General");
                    var settings=w.tutorialPreferences().dialog().getScene();
                    CheckBox buffering=(CheckBox)settings.lookup("#prefs-keyboard-buffering");
                    CheckBox doubleClick=(CheckBox)settings.lookup("#prefs-double-click-enter");
                    if (!buffering.isSelected() || doubleClick.isSelected())
                        throw new AssertionError("Terminal Input shows the wrong setting defaults");
                    buffering.fire();
                    if (w.keyboardBuffering()) throw new AssertionError("Buffering did not disable immediately");
                    w.closeSettings();
                    keys(pane,"NO"); key(pane,KeyCode.ENTER,false);
                });
                await(() -> !store.load().keyboardBuffering(),"Explicit off did not persist");
                send(a,keyboardScreen(11,3,true));
                await(() -> ready(pane,11),"Host did not reopen after disabling buffering");
                noEnter(a);
                if (fx(() -> pane.screen().getCharacters()[10*80+10]=='Q' || pane.screen().getCharacters()[10*80+10]=='N'))
                    throw new AssertionError("Disabled or discarded input leaked to the next display");

                fxRun(() -> { layout(w); pane.view().forceSurfaceRender(); });
                var target=fx(() -> cell(pane,11,25));
                fxRun(() -> { click(pane,target,target,1,false); click(pane,target,target,2,false); });
                noEnter(a);
                fxRun(() -> {
                    w.preferences("General");
                    var settings=w.tutorialPreferences().dialog().getScene();
                    ((CheckBox)settings.lookup("#prefs-double-click-enter")).fire();
                    ((CheckBox)settings.lookup("#prefs-keyboard-buffering")).fire();
                    // Clickable function-key labels are on unless turned off.
                    if (!((CheckBox)settings.lookup("#prefs-clickable-function-keys")).isSelected())
                        throw new AssertionError("Clickable function-key labels should be on by default");
                    w.closeSettings();
                    if (!w.doubleClickEnter() || !w.keyboardBuffering() || !w.clickableFunctionKeys()) throw new AssertionError("Input toggles did not apply");
                    w.activate(other);
                    other.view().requestFocus();
                    click(pane,target,target,1,false);
                    if (w.active()!=pane) throw new AssertionError("First click did not focus the target pane");
                });
                await(() -> store.load().doubleClickEnter() && store.load().keyboardBuffering(),"Input toggles did not persist");
                noEnter(a);
                fxRun(() -> click(pane,target,target,2,false));
                aid(a,0xf1,11,25);
                fxRun(() -> { click(pane,target,target,1,false); click(pane,target,target,2,false); });
                send(a,keyboardScreen(11,3,true));
                await(() -> ready(pane,11),"Mouse fixture did not reopen");
                noEnter(a); noEnter(b);
                fx(() -> {
                    Point2D outside=new Point2D(-1,target.getY()),drag=cell(pane,11,29);
                    click(pane,outside,outside,1,false); click(pane,outside,outside,2,false);
                    click(pane,target,target,1,true); click(pane,target,target,2,true);
                    click(pane,target,target,1,false); click(pane,target,drag,2,false);
                    if ((int)field(pane.view(),"anchor")<0 || (int)field(pane.view(),"end")<0)
                        throw new AssertionError("Double-click gesture broke drag selection");
                    pane.view().forceSurfaceRender();
                    var hint=cell(pane,21,5);
                    click(pane,hint,hint,1,false); click(pane,hint,hint,2,false);
                    return null;
                });
                a.setSoTimeout(3500);
                byte[] function=DemoHost.clientRecord(a.getInputStream());
                if (function.length<13 || (function[12]&255)!=0x34)
                    throw new AssertionError("Function-key target must send only its own AID, not Enter");
                noEnter(a);

                fxRun(() -> {
                    keys(pane,"Z".repeat(257)); key(pane,KeyCode.ENTER,false);
                    if (!pane.noticeOverlay().messageText().contains("Keyboard buffer full"))
                        throw new AssertionError("Buffer overflow was not reported");
                });
                send(a,keyboardScreen(13,3,true));
                await(() -> ready(pane,13),"Host did not reopen after overflow");
                noEnter(a);
                if (fx(() -> pane.screen().getCharacters()[12*80+10]=='Z')) throw new AssertionError("Overflow submitted partial input");
                fxRun(() -> { key(pane,KeyCode.ENTER,false); keys(pane,"XYZ"); key(pane,KeyCode.ENTER,false); });
                aid(a,0xf1,13,11);
                send(a,keyboardScreen(14,3,true,true));
                await(pane::recoverableInputError,"Buffered alpha should hit the normal numeric-field input error");
                a.setSoTimeout(3500);
                byte[] error=DemoHost.clientRecord(a.getInputStream());
                if ((error[7]&255)!=1) throw new AssertionError("Expected the standard operator-error response, not an AID");
                fxRun(() -> {
                    key(pane,KeyCode.TAB,false);
                    if (pane.recoverableInputError()) throw new AssertionError("Tab did not clear the replayed input error");
                });
                send(a,keyboardScreen(13,3,true));
                await(() -> ready(pane,13),"Host did not reopen after a buffered operator error");
                noEnter(a);
                if (fx(() -> pane.screen().getCharacters()[12*80+10]=='Y')) throw new AssertionError("Input survived a replay error");
                fxRun(() -> { key(pane,KeyCode.ENTER,false); keys(pane,"R"); key(pane,KeyCode.ENTER,false); });
                aid(a,0xf1,13,11);
            }
            try (Socket replacement=connect(server,pane,true)) {
                send(replacement,keyboardScreen(15,3,true));
                await(() -> ready(pane,15),"Replacement connection did not open");
                noEnter(replacement);
                if (fx(() -> pane.screen().getCharacters()[14*80+10]=='R')) throw new AssertionError("Input leaked across reconnect");
            }
            System.out.println("Terminal input defaults, persistence, split reads, FIFO/wire, pane isolation, mouse gestures, overflow and reconnect passed.");
        }

    private static void hostWait(ServerSocket server,SessionPane first,SessionPane second) throws Exception {
        try (Socket ready=connect(server,first,false); Socket slow=connect(server,second,false)) {
            numericReady(ready,first);
            await(() -> waitingOverlay(second),3,"Silent first host screen did not show loading dots");
            if (fx(() -> waitingOverlay(first) || reconnectShown(second)))
                throw new AssertionError("Immediate reply or grace period exposed the wrong status");
            if (fx(() -> first.type('X') || !first.recoverableInputError()))
                throw new AssertionError("Expected distinct local numeric error");
            expectNumericError(ready);
            fx(() -> {
                var overlay=second.lookup("#host-wait");
                var elapsed=(PauseTransition)field(overlay,"escalation");
                if (!elapsed.getDuration().equals(Duration.seconds(120)) || reconnectShown(second))
                    throw new AssertionError("Reconnect must wait for two minutes");
                elapsed.jumpTo(Duration.seconds(119.8));
                if (reconnectShown(second)) throw new AssertionError("Reconnect showed before two minutes");
                return null;
            });
            await(() -> reconnectShown(second),3,"Silent pane did not offer manual Reconnect at 120 seconds");
            if (fx(() -> waitingOverlay(first))) throw new AssertionError("Local operator error started the host wait timer");
            noEnter(slow);
            numericReady(slow,second);
            await(() -> !waitingOverlay(second) && !reconnectShown(second),"Late host reply did not clear loading");
        }
        try (Socket peer=connect(server,second,true)) {
            numericReady(peer,second);
            if (!fx(() -> second.send(KeyMnemonic.ENTER))) throw new AssertionError("Host AID refused");
            expectEnter(peer);
            await(() -> waitingOverlay(second),3,"Real host-busy AID did not show the overlay");
            try (Socket fresh=connect(server,second,true)) {
                numericReady(fresh,second);
                await(() -> !waitingOverlay(second),"Reconnect left an old overlay visible");
                if (fx(() -> reconnectShown(second))) throw new AssertionError("Old timeout survived reconnect");
            }
        }
        System.out.println("Host wait passed: initial grace, independent panes, late host response, real AID, local error and reconnect.");
    }

    private static void numericReady(Socket peer,SessionPane pane) throws Exception {
        send(peer,numericDisplay());
        await(() -> pane.connected() && !pane.screen().getOIA().isKeyBoardLocked()
                && pane.screen().getScreenFields().getSize()==1 && pane.screen().getScreenFields().getField(0).isNumeric()
                && !pane.recoverableInputError(),"Numeric display did not become ready");
        fxRun(() -> fieldStart(pane));
    }

    private static int numericStart(SessionPane pane) { return pane.screen().getScreenFields().getField(0).startPos(); }

    private static void fieldStart(SessionPane pane) {
        int position=numericStart(pane),cols=pane.screen().getColumns();
        pane.screen().setCursor(position/cols+1,position%cols+1);
    }

    private static void expectNumericError(Socket peer) throws Exception {
        peer.setSoTimeout(3500);
        byte[] record=DemoHost.clientRecord(peer.getInputStream());
        if (record.length!=12 || (record[7]&255)!=1 || (record[9]&255)!=0 || (record[11]&255)!=0x09)
            throw new AssertionError("Expected the existing numeric operator error response");
    }

    private static void operatorReset(Workspace w,StateStore store,SessionPane first,SessionPane second,Socket a,Socket b) throws Exception {
        numericReady(a,first);
        numericReady(b,second);
        var check=fx(() -> {
            w.preferences("General");
            var setting=(CheckBox)w.tutorialPreferences().dialog().getScene().lookup("#prefs-auto-reset-typing-errors");
            if (setting==null || !setting.isVisible() || setting.isSelected() || w.autoResetTypingErrors())
                throw new AssertionError("Expected visible, default-off General setting");
            if (first.type('X') || !first.recoverableInputError() || !first.resetCalloutBox().isVisible())
                throw new AssertionError("Opt-out must still show the manual Reset and reject the key");
            if (children(first).stream().filter(n -> n instanceof javafx.scene.control.Button button && "Reset".equals(button.getText())).count()!=1)
                throw new AssertionError("Manual recovery must have exactly one Reset button");
            if (!first.send(KeyMnemonic.RESET) || first.recoverableInputError())
                throw new AssertionError("Manual Reset did not clear the local typing error");
            setting.fire();
            return setting;
        });
        expectNumericError(a);
        noEnter(a);
        await(() -> !w.tutorialPreferences().saving(),"Opt-in did not finish saving");
        if (!store.load().autoResetTypingErrors())
            throw new AssertionError("Opt-in was not persisted");
        var calloutShown=new java.util.concurrent.atomic.AtomicBoolean();
        fx(() -> {
            javafx.beans.value.ChangeListener<Boolean> watcher=(o,old,visible) -> {
                if (visible) calloutShown.set(true);
            };
            first.resetCalloutBox().visibleProperty().addListener(watcher);
            try {
                for (char key:"XXX[]XYZ".toCharArray()) {
                    if (first.type(key) || first.recoverableInputError() || first.screen().getOIA().isKeyBoardLocked()
                            || (boolean)field(first.screen().getScreenFields().getCurrentField(),"mdt"))
                        throw new AssertionError("Repeated bad keys must be discarded without leaving input locked");
                }
                int start=first.screen().getCurrentPos();
                for (int i=0;i<3;i++) {
                    if (first.send(KeyMnemonic.BACK_SPACE) || first.recoverableInputError()
                            || first.screen().getOIA().isKeyBoardLocked() || first.screen().getCurrentPos()!=start)
                        throw new AssertionError("Backspace at the field boundary must reject without moving the cursor or locking");
                }
            } finally {
                first.resetCalloutBox().visibleProperty().removeListener(watcher);
            }
            if (calloutShown.get() || first.resetCalloutBox().isVisible()
                    || !first.noticeOverlay().isVisible() || !first.noticeOverlay().isMouseTransparent()
                    || !first.noticeOverlay().messageText().contains("Input reset automatically") || !first.type('5')
                    || first.screen().getCharacters()[numericStart(first)]!='5'
                    || second.screen().getCurrentPos()-1!=numericStart(second) || second.recoverableInputError())
                throw new AssertionError("A rejected key must be locally reset without mutation or impacting another pane");
            if (!first.send(KeyMnemonic.BACK_SPACE) || first.screen().getCharacters()[numericStart(first)]=='5'
                    || !first.type('5'))
                throw new AssertionError("Valid Backspace and typing must still work inside the field");
            second.screen().setCursor(1,1);
            char before=second.screen().getCharacters()[0];
            if (second.type('X') || second.recoverableInputError() || second.screen().getOIA().isKeyBoardLocked()
                    || second.screen().getCharacters()[0]!=before
                    || !((TransientNotice)field(second,"noticeOverlay")).messageText().contains("Key rejected"))
                throw new AssertionError("Protected text was mutated or the local keyboard stayed locked");
            for (var key:java.util.List.of(KeyMnemonic.BACK_SPACE,KeyMnemonic.DELETE,KeyMnemonic.ERASE_EOF,
                    KeyMnemonic.ERASE_FIELD,KeyMnemonic.FIELD_EXIT,KeyMnemonic.FIELD_PLUS,KeyMnemonic.END_OF_FIELD)) {
                if (second.send(key) || second.recoverableInputError() || second.resetCalloutBox().isVisible()
                        || second.screen().getOIA().isKeyBoardLocked() || second.screen().getCharacters()[0]!=before)
                    throw new AssertionError("Protected area did not recover from "+key);
            }
            fieldStart(second);
            if (second.send(KeyMnemonic.DUP_FIELD) || second.recoverableInputError())
                throw new AssertionError("DUP disabled by the field must be rejected locally");
            return null;
        });
        noEnter(a);
        noEnter(b);
        await(() -> !first.noticeOverlay().isVisible(),"Automatic reset toast did not dismiss");

        fx(() -> {
            if (first.paste("6X7") || first.recoverableInputError() || first.resetCalloutBox().isVisible()
                    || first.screen().getCharacters()[numericStart(first)+1]!='6'
                    || first.screen().getCharacters()[numericStart(first)+2]=='7'
                    || !first.noticeOverlay().messageText().equals("Paste stopped after 1 character. Input reset automatically.")
                    || !first.type('8') || first.screen().getCharacters()[numericStart(first)+2]!='8')
                throw new AssertionError("Paste must stop at the bad character, recover locally and accept the next key");
            return null;
        });
        noEnter(a);
        send(a,gds(2,new byte[]{4,0x21,0x20,(byte)0xc5}));
        await(first::recoverableInputError,"Host Write Error Code did not inhibit input");
        fxRun(() -> {
            if (first.type('7') || first.send(KeyMnemonic.BACK_SPACE) || !first.recoverableInputError()
                    || !first.screen().getOIA().isKeyBoardLocked())
                throw new AssertionError("Opt-in must not reset a host Write Error Code");
        });
        noEnter(a);
        numericReady(a,first);
        fxRun(() -> {
            if (!first.send(KeyMnemonic.ENTER) || !first.screen().getOIA().isKeyBoardLocked()
                    || first.recoverableInputError() || first.type('7') || first.send(KeyMnemonic.DELETE)
                    || !first.screen().getOIA().isKeyBoardLocked())
                throw new AssertionError("Opt-in must not reset a host-busy pane after an AID");
        });
        expectEnter(a);
        noEnter(a);
        var autoEnter=new ByteArrayOutputStream();
        command(autoEnter,4,0x40,4,0x11,0,8);
        command(autoEnter,0x11,4,1,0x1d,0x40,0x88,0x24,0,2); // Mandatory, Auto Enter.
        command(autoEnter,4,0x42,0,0);
        send(b,gds(3,autoEnter.toByteArray()));
        await(() -> second.screen().getScreenFields().getSize()==1
                && second.screen().getScreenFields().getField(0).isMandatoryEnter()
                && !second.screen().getOIA().isKeyBoardLocked(),"Mandatory Auto Enter field wasn't ready");
        fxRun(() -> {
            fieldStart(second);
            if (second.send(KeyMnemonic.FIELD_EXIT) || second.recoverableInputError()
                    || second.screen().getOIA().isKeyBoardLocked() || second.resetCalloutBox().isVisible())
                throw new AssertionError("Rejected Field Exit must recover without running the field's Auto Enter");
        });
        noEnter(b);
        fxRun(check::fire);
        await(() -> !w.tutorialPreferences().saving(),"Opt-out did not finish saving");
        if (store.load().autoResetTypingErrors()) throw new AssertionError("Opt-out was not persisted");
        numericReady(b,second);
        fxRun(() -> {
            if (second.paste("X7") || !second.recoverableInputError() || !second.resetCalloutBox().isVisible())
                throw new AssertionError("Opted-out paste must still require manual Reset");
        });
        expectNumericError(b);
        fxRun(check::fire);
        await(() -> w.autoResetTypingErrors() && !w.tutorialPreferences().saving(),"Re-enabled option did not save");
        fxRun(() -> w.tutorialPreferences().forceDispose());
        System.out.println("Input reset passed: repeated typing and editing errors, Auto Enter on rejection, persistence, failed paste and host inhibition.");
    }

    private static void assertDiagnostic(SessionPane pane,String reason,int fields) throws Exception {
        String report=fx(pane::startupNoticeDiagnostic);
        if (!report.contains(reason) || !report.contains("Display: 24 x 80; format fields: "+fields)
                || report.contains("TESTUSER") || report.contains("TESTSCREEN") || report.contains("123456")
                || report.contains("127.0.0.1") || report.contains("DEMOA") || report.contains("Display Program Messages"))
            throw new AssertionError("Startup notice diagnostic did not report only the expected state");
    }

    private static void assertSavedSetting(Workspace workspace,StateStore store,boolean enabled) throws Exception {
        await(() -> !workspace.tutorialPreferences().saving(),"Checkbox did not finish saving");
        if (store.load().skipQueueNotice()!=enabled) throw new AssertionError("Checkbox change was not persisted");
    }
}
