package fish.model;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.function.Consumer;

/** A settings file with missing or unreadable entries still opens: what it holds is kept, the rest takes its default. */
public final class WorkspaceRepairSmoke {
    private static int checks;
    private static void check(boolean passed,String detail) {
        checks++;
        if (!passed) throw new AssertionError(detail);
    }

    private static void delete(Path root) throws IOException {
        try (var walk=Files.walk(root)) {
            for (Path path:walk.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        }
    }

    /** A realistic workspace: two profiles, two panes, a custom shortcut and non-default choices. */
    private static StateStore.State sample() {
        Profile first=new Profile(new UUID(7,1),"Production","prod.example.com",23,"PRODDSP1","QUSER",false,false,"37","Phosphor","None",1.25,java.util.Map.of(),"");
        Profile second=new Profile(new UUID(7,2),"Development","dev.example.com",992,"","QPGMR",false,false,"37","Ice","None",1,java.util.Map.of(),"");
        Layout layout=new Layout.Split(true,.5,new Layout.Leaf(new UUID(8,1),first.id()),new Layout.Leaf(new UUID(8,2),second.id()));
        return new StateStore.State(List.of(first,second),layout,1400,900,AppTheme.Midnight,second.id(),java.util.Map.of("Reconnect","ctrl alt F5"),false)
                .withOptions(StateStore.Options.defaults().withClickableLinks(false));
    }

    /** Opens a damaged copy and returns what Fish reads, with the notes it would show. */
    private static StateStore.State repaired(String what,List<String> expectNotes,Consumer<Properties> damage) throws IOException {
        Path directory=Files.createTempDirectory(Path.of("build"),"repair-");
        try {
            try (StateStore writer=new StateStore(directory)) { writer.save(sample()); }
            Properties values=StateStore.readProperties(directory.resolve("workspace.xml"));
            damage.accept(values);
            java.io.ByteArrayOutputStream data=new java.io.ByteArrayOutputStream();
            values.storeToXML(data,"damaged","UTF-8");
            byte[] original=data.toByteArray();
            Files.write(directory.resolve("workspace.xml"),original);
            try (StateStore store=new StateStore(directory)) {
                boolean strict=true;
                try { store.load(); } catch (IOException refused) { strict=false; }
                check(!strict,what+": the strict reader refuses this file");
                StateStore.State state=store.loadRepaired();
                List<String> notes=store.repairs();
                Path backup=store.repairBackup();
                check(!notes.isEmpty() && backup!=null && java.util.Arrays.equals(Files.readAllBytes(backup),original),
                        what+": the change is reported and the original kept byte for byte");
                for (String expected:expectNotes)
                    check(notes.stream().anyMatch(note -> note.contains(expected)),what+": expected a note about \""+expected+"\" in "+notes);
                check(StateStore.properties(store.load()).equals(StateStore.properties(state)) && store.repairs().isEmpty(),
                        what+": the repaired file is saved and then reads cleanly");
                return state;
            }
        } finally { delete(directory); }
    }

    private static boolean refused(Consumer<Properties> damage) throws IOException {
        Path directory=Files.createTempDirectory(Path.of("build"),"repair-");
        try {
            try (StateStore writer=new StateStore(directory)) { writer.save(sample()); }
            Properties values=StateStore.readProperties(directory.resolve("workspace.xml"));
            damage.accept(values);
            java.io.ByteArrayOutputStream data=new java.io.ByteArrayOutputStream();
            values.storeToXML(data,"damaged","UTF-8");
            byte[] original=data.toByteArray();
            Files.write(directory.resolve("workspace.xml"),original);
            try (StateStore store=new StateStore(directory)) {
                try { store.loadRepaired(); return false; }
                catch (IOException expected) {
                    try (var files=Files.list(directory)) {
                        check(files.noneMatch(p -> p.getFileName().toString().startsWith("workspace-recovery-"))
                                && java.util.Arrays.equals(Files.readAllBytes(directory.resolve("workspace.xml")),original),
                                "A file that cannot be repaired is left exactly as it was, with no copy made");
                    }
                    return true;
                }
            }
        } finally { delete(directory); }
    }

    public static void main(String[] args) throws Exception {
        StateStore.State good=sample();
        String firstId=good.profiles().getFirst().id().toString(),secondId=good.profiles().get(1).id().toString();

        StateStore.State state=repaired("missing entries",List.of("window theme","update setting"),p -> {
            p.remove("appTheme"); p.remove("updates.channel"); p.remove("highlightActive"); p.remove("info.header"); p.remove("tutorial.status");
        });
        check(state.profiles().size()==2 && state.layout().leaves().size()==2 && state.width()==1400 && !state.clickableLinks()
                && state.shortcuts().equals(java.util.Map.of("Reconnect","ctrl alt F5")),"Everything that was in the file is kept");
        check(state.appTheme()==StateStore.freshState().appTheme() && state.updates().channel()==UpdateSettings.defaults().channel(),
                "Missing entries take their defaults");

        state=repaired("unreadable values",List.of("Reconnecting when Fish opens","window size"),p -> {
            p.setProperty("connectOnStartup","yes"); p.setProperty("width","wide"); p.setProperty("appearance.cursorStyle","LASER");
        });
        check(state.height()==900 && state.profiles().size()==2 && state.layout().leaves().size()==2,"Unreadable values do not cost anything else");

        state=repaired("an entry from elsewhere",List.of("does not recognise"),p -> p.setProperty("plugin.sidebar","on"));
        check(StateStore.properties(state).equals(StateStore.properties(good)),"An unknown entry is left out and nothing else changes");

        state=repaired("a partial profile",List.of("In Development"),p -> {
            p.remove("profile."+secondId+".port"); p.remove("profile."+secondId+".codePage"); p.setProperty("profile."+secondId+".zoom","big");
        });
        check(state.profiles().get(1).host().equals("dev.example.com") && state.profiles().get(1).username().equals("QPGMR")
                && state.profiles().get(1).port()==Profile.kerberosDefault().port() && state.profiles().getFirst().zoom()==1.25,
                "A profile keeps what it has; only its missing parts are defaults, and other profiles are untouched");

        state=repaired("a missing profile list",List.of("list of profiles was rebuilt"),p -> p.remove("profiles"));
        check(state.profiles().size()==2 && state.layout().leaves().size()==2,"Profiles found in the file are not lost with their list");

        state=repaired("a deleted profile still in use",List.of("no longer exists"),p -> {
            p.setProperty("profiles",firstId);
            for (String key:p.stringPropertyNames()) if (key.startsWith("profile."+secondId+".")) p.remove(key);
        });
        check(state.profiles().size()==1 && state.layout().leaves().size()==2
                && state.layout().leaves().stream().allMatch(leaf -> leaf.profile().toString().equals(firstId)) && state.lastProfile().toString().equals(firstId),
                "Panes that used a missing profile keep their place and use the first profile");

        state=repaired("an unreadable arrangement",List.of("opens with one pane"),p -> p.setProperty("layout","not a layout"));
        check(state.layout().leaves().size()==1 && state.profiles().size()==2 && state.appTheme()==AppTheme.Midnight,
                "Only the arrangement is given up");

        state=repaired("unreadable shortcuts",List.of("shortcut"),p -> p.setProperty("binding.Reconnect","Hyper+Banana"));
        check(state.profiles().size()==2 && state.layout().leaves().size()==2 && state.appTheme()==AppTheme.Midnight,
                "Only the shortcuts are given up");

        state=repaired("a profile that cannot be used",List.of("Production had settings"),p -> p.setProperty("profile."+firstId+".port","999999"));
        check(state.profiles().getFirst().name().equals("Production") && state.profiles().getFirst().host().equals("prod.example.com")
                && state.profiles().get(1).port()==992 && state.layout().leaves().size()==2,"One unusable profile keeps its identity and costs nothing else");

        state=repaired("several damaged parts",List.of(),p -> {
            p.setProperty("layout","???"); p.setProperty("binding.Reconnect","Hyper+Banana"); p.remove("appTheme"); p.setProperty("height","-4");
        });
        check(state.profiles().size()==2 && state.profiles().get(1).host().equals("dev.example.com"),"Even several damaged parts leave the profiles");

        state=repaired("no format stated",List.of("which format"),p -> p.remove("version"));
        check(StateStore.properties(state).equals(StateStore.properties(good)),"A file that only lacks its format reads in full");

        state=repaired("the notice turned off",List.of(),p -> { p.setProperty("repairWarnings","false"); p.remove("appTheme"); });
        check(!state.repairWarnings() && !StateStore.properties(state).containsKey("clickableFunctionKeys")
                && "false".equals(StateStore.properties(state).getProperty("repairWarnings")),"The choice not to be told is read and saved like any other");
        check(StateStore.freshState().repairWarnings() && !StateStore.properties(StateStore.freshState()).containsKey("repairWarnings"),
                "The notice is on unless it is turned off");

        // Clickable function-key labels are on unless the file says otherwise. A file from 0.10, which wrote the
        // entry only when it was on, has none and so reads as on; "false" is kept, and "true" is the default again.
        check(StateStore.freshState().clickableFunctionKeys() && good.clickableFunctionKeys()
                && !StateStore.properties(good).containsKey("clickableFunctionKeys"),"Function-key labels are on when the file has no entry");
        Properties optedOut=StateStore.properties(good.withTerminalInput(false,false));
        check("false".equals(optedOut.getProperty("clickableFunctionKeys")),"Turning function-key labels off is written to the file");
        state=repaired("function-key labels turned off",List.of(),p -> { p.setProperty("clickableFunctionKeys","false"); p.remove("appTheme"); });
        check(!state.clickableFunctionKeys() && "false".equals(StateStore.properties(state).getProperty("clickableFunctionKeys")),
                "An explicit opt-out is read and survives a repair");
        state=repaired("function-key labels stated as on",List.of(),p -> { p.setProperty("clickableFunctionKeys","true"); p.remove("appTheme"); });
        check(state.clickableFunctionKeys() && !StateStore.properties(state).containsKey("clickableFunctionKeys"),
                "An entry a 0.10 workspace wrote for on still reads as on");

        check(refused(p -> p.setProperty("version","99")),"A file from a newer Fish is never guessed at");
        check(refused(p -> p.setProperty("version","12")),"An older format keeps its own migration rules and is never guessed at");

        Path directory=Files.createTempDirectory(Path.of("build"),"repair-");
        try {
            Files.writeString(directory.resolve("workspace.xml"),"this is not a settings file",StandardCharsets.UTF_8);
            try (StateStore store=new StateStore(directory)) {
                boolean failed=false;
                try { store.loadRepaired(); } catch (IOException expected) { failed=true; }
                check(failed && Files.readString(directory.resolve("workspace.xml")).equals("this is not a settings file"),
                        "Something that is not a settings file is left for the person to decide about");
            }
        } finally { delete(directory); }
        System.out.println("Workspace repair: "+checks+" checks passed.");
    }
}
