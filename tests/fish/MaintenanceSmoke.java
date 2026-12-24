package fish.update;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.function.LongConsumer;
import fish.*;
import fish.install.UserInstaller;
import fish.model.*;

/** Isolated state, an update folder in a scratch folder and an injected installer platform; never runs a real installer or reads a real update folder. */
public final class MaintenanceSmoke {
    private static int checks;
    private static final byte[] EXE=UpdateShareFixture.EXE;
    private static final UpdateSettings.Channel ALL=UpdateSettings.Channel.PREVIEW_PATCHES,STABLE=UpdateSettings.Channel.STABLE;
    private static byte[] bytes(String value) { return value.getBytes(StandardCharsets.UTF_8); }
    private static void check(boolean value,String message) { checks++; if (!value) throw new AssertionError(message); }
    @FunctionalInterface interface Operation { void run() throws Exception; }
    private static void rejects(Operation action,String message) throws Exception {
        boolean failed=false;
        try { action.run(); } catch (IOException | IllegalArgumentException e) { failed=true; }
        check(failed,message);
    }
    /** The way a check or copy went wrong; fails when it did not go wrong, or went wrong in some unclassified way. */
    private static Updates.Problem problem(Operation action,String message) throws Exception {
        try { action.run(); }
        catch (Updates.Problem expected) { checks++; return expected; }
        catch (IOException other) { throw new AssertionError(message+": "+other,other); }
        throw new AssertionError(message+": it succeeded");
    }
    private static void kind(Updates.Problem.Kind kind,Operation action,String message) throws Exception {
        Updates.Problem found=problem(action,message);
        check(found.kind()==kind && !found.headline().isBlank() && !found.getMessage().toLowerCase(Locale.ROOT).contains("up to date"),
                message+": "+found.kind()+" / "+found.getMessage());
    }
    private static String version(Optional<Updates.Release> release) { return release.map(r -> r.version().toString()).orElse("none"); }
    private static void versions() throws Exception {
        check(Updates.Version.parse("0.7.10").compareTo(Updates.Version.parse("v0.7.2"))>0,"Numeric, not lexical version comparison");
        for (String invalid:List.of("latest","0.7","v0.7.1-beta","1.2.3.4","01.2.3","-1.0.0","9999999.1.1","1/2/3"))
            rejects(() -> Updates.Version.parse(invalid),"Reject malformed version "+invalid);
        check(Updates.releaseFolder("0.7.2") && Updates.releaseFolder("10.0.0"),"A release folder is named by its version");
        for (String other:List.of("v0.7.2","0.7","0.7.2 ","0.7.2.","00.7.2","0.7.2-beta","..","0.7.2\\..","0.7.2/..",".publishing-0.7.2-ab12cd34","latest",""))
            check(!Updates.releaseFolder(other),"Nothing else is a release folder: '"+other+"'");
        rejects(() -> new UpdateSettings(true,ALL,"v0.7.2"),"Ignore key is exact numeric version");
        check(UpdateSettings.defaults().ignore("0.7.2").ignoredVersion().equals("0.7.2"),"Exact-version ignore persists");
    }
    private static void state(Path directory) throws Exception {
        Profile first=Profile.kerberosDefault(),second=first.duplicate(),third=first.duplicate();
        Layout layout=Layout.bounded(List.of(new Layout.Leaf(UUID.randomUUID(),first.id()),new Layout.Leaf(UUID.randomUUID(),second.id())));
        first=first.withLayout(layout.encode()); second=second.withLayout(layout.encode());
        var updates=new UpdateSettings(false,UpdateSettings.Channel.STABLE,"0.7.2",true);
        StateStore.State state=new StateStore.State(List.of(first,second,third),layout,1200,800,AppTheme.Charcoal,first.id(),
                Map.of(),false,Appearance.defaults(),StateStore.Tutorial.COMPLETED,true,updates);
        List<Profile> moved=ProfileManagement.move(state.profiles(),second.id(),-1);
        check(moved.getFirst().id().equals(second.id()) && moved.get(1).id().equals(first.id()),"Move preserves stable IDs and exact order");
        check(ProfileManagement.move(moved,second.id(),-1).equals(moved),"Top boundary is safe");
        UUID deleted=first.id();
        StateStore.State result=ProfileManagement.delete(state,deleted);
        check(result.profiles().size()==2 && result.lastProfile().equals(second.id()),"Delete chooses first remaining profile");
        UUID replacement=second.id();
        check(result.layout().leaves().size()==2 && result.layout().leaves().stream().allMatch(l -> l.profile().equals(replacement)),"Delete remaps panes, does not remove them");
        check(Layout.decode(result.profiles().getFirst().savedLayout()).leaves().stream().noneMatch(l -> l.profile().equals(deleted)),"Saved layouts have no dangling profiles");
        check(result.updates().equals(updates) && result.connectOnStartup(),"Delete preserves unrelated settings");
        StateStore.State one=StateStore.freshState();
        rejects(() -> ProfileManagement.delete(one,one.profiles().getFirst().id()),"Last profile cannot disappear silently");
        Profile source=new Profile(UUID.randomUUID(),"Login fixture","fixture.invalid",23,"","FIXTURE",true,true,"37","Phosphor","None",1,Map.of(),"");
        Profile dependent=new Profile(UUID.randomUUID(),"Dependent","other.invalid",23,"","",false,false,"37","Phosphor","None",1,Map.of(),"",source.id());
        StateStore.State linked=new StateStore.State(List.of(source,dependent),new Layout.Leaf(UUID.randomUUID(),dependent.id()),1200,800);
        rejects(() -> ProfileManagement.delete(linked,source.id()),"Dependent login blocks source deletion");
        check(ProfileManagement.delete(linked,dependent.id()).profiles().getFirst().equals(source),"Deleting dependent retains source login metadata");
        Path active=directory.resolve("Fish"); Files.createDirectory(active);
        Path untouched=active.resolve("unrelated-user-file.txt"); Files.writeString(untouched,"synthetic unrelated file");
        try (StateStore store=new StateStore(active)) {
            store.save(state);
            check(Main.defaultDirectory(directory).equals(active),"Default Fish workspace directory selection remains stable");
            check(UserInstaller.defaultInstallDirectory(directory).equals(directory.resolve("Programs").resolve("Fish")),
                    "Per-user non-admin installation targets LocalAppData\\Programs\\Fish");
            var legacy=StateStore.properties(state); legacy.remove("appearance.cursorStyle"); legacy.setProperty("version","10");
            legacy.remove("addProfile"); legacy.remove("savedLayouts"); legacy.remove("selectedLayout");
            legacy.remove("windows"); legacy.remove("info.footerDevice");
            legacy.remove("updates.startup"); legacy.remove("updates.channel"); legacy.remove("updates.ignoredVersion");
            legacy.remove("updates.startupPatches");
            var migrated=store.decode(legacy);
            check(migrated.profiles().equals(state.profiles()) && migrated.connectOnStartup(),"Version 10 Kerberos/profile/startup metadata preserved");
            check(migrated.updates().equals(UpdateSettings.defaults()),"Version 10 receives explicit update defaults");
            var beforePatches=StateStore.properties(state);
            beforePatches.remove("updates.startupPatches");
            check(store.decode(beforePatches).updates().equals(new UpdateSettings(false,UpdateSettings.Channel.STABLE,"0.7.2")),
                    "Existing update preferences retain startup, channel and hidden version with patches off");
            beforePatches.setProperty("updates.startupPatches","yes");
            rejects(() -> store.decode(beforePatches),"Invalid patch preference is not silently accepted");
            check(updates.ignore("0.8.0").startupPatches(),"Hiding a version preserves the patch preference");
            var bad=(Properties)legacy.clone(); bad.setProperty("updates.startup","false");
            rejects(() -> store.decode(bad),"Reject relabeled new preferences");
            StateStore.State loaded=store.load();
            check(loaded.equals(state),"Complete format 11 roundtrip");
            rejects(() -> new StateStore(active),"Exclusive workspace lock retained");
            store.factoryReset();
            rejects(() -> store.save(state),"Old autosave cannot resurrect reset workspace");
            check(Files.readString(untouched).equals("synthetic unrelated file"),"Factory reset touches no unknown files");
        }
        try (StateStore store=new StateStore(active)) {
            var fresh=store.load(); Profile profile=fresh.profiles().getFirst();
            check(fresh.profiles().size()==1 && !profile.id().equals(deleted),"Fresh default gets a new identity");
            check(profile.authentication()==Profile.Authentication.KERBEROS && profile.host().equals("10.1.2.3") && profile.port()==23,"Factory Kerberos endpoint");
            check(fresh.tutorial()==StateStore.Tutorial.NEW && fresh.connectOnStartup(),"New/factory startup uses the user-approved connection default");
            check(fresh.appearance().equals(Appearance.defaults()) && fresh.updates().equals(UpdateSettings.defaults()),"Reset clears custom appearance and hidden update choices");
            check(Main.defaultDirectory(directory).equals(active),"Legacy state cannot resurrect through fallback");
            String revision=store.revision(); Files.writeString(store.file(),"\n",StandardOpenOption.APPEND);
            rejects(store::factoryReset,"Stale reset cannot overwrite an external write");
            check(store.revision().equals(revision),"Rejected reset keeps revision");
        }
        Path config=directory.resolve("config"); Files.createDirectory(config);
        try (StateStore store=new StateStore(config)) { store.save(result); }
        Path exported=directory.resolve("export.xml");
        ByteArrayOutputStream output=new ByteArrayOutputStream(),error=new ByteArrayOutputStream();
        for (String command:List.of("export","validate","apply")) {
            int code=Configuration.run(new String[]{command,"--data-dir",config.toString(),"--file",exported.toString()},new PrintStream(output),new PrintStream(error));
            check(code==0,"Production configuration "+command+": "+error);
        }
        try (StateStore store=new StateStore(config)) { check(store.load().equals(result),"Config apply retains ordering/update metadata"); }
        check(ConfigSchema.document().contains("updates.ignoredVersion"),"Complete schema includes update settings");
    }
    private static final class FakePlatform implements Updates.Platform {
        int inspections,launches; boolean refuse;
        @Override public void inspectAndMark(Path file) throws IOException {
            inspections++; if (refuse) throw new IOException("Synthetic signature/policy rejection");
        }
        @Override public void launch(Path file,String hash,long pid,Path directory) { launches++; }
    }
    /** A source with the faults only an injected one can have: an update folder that hangs, or answers with something other than its files. */
    private static final class Faulty implements Updates.Source {
        final Updates.Source real;
        int reads;
        boolean fail,truncate,oversize,cancelCopy;
        volatile java.util.concurrent.CountDownLatch hang,hangCopy;
        Faulty(Path folder) { real=Updates.at(folder); }
        private void pause(java.util.concurrent.CountDownLatch latch) throws IOException {
            if (latch==null) return;
            try { latch.await(); } catch (InterruptedException e) { throw new InterruptedIOException("fixture released"); }
        }
        @Override public String place() { return real.place(); }
        @Override public List<String> folders() throws IOException {
            reads++; pause(hang);
            if (fail) throw new IOException("Synthetic network failure");
            return real.folders();
        }
        @Override public long size(String folder,String file) throws IOException { reads++; return real.size(folder,file); }
        @Override public void copy(String folder,String file,OutputStream out,long limit,Updates.Cancel cancel,LongConsumer progress) throws IOException {
            reads++;
            if (!file.endsWith(".exe")) { real.copy(folder,file,out,limit,cancel,progress); return; }
            pause(hangCopy);
            if (fail) throw new IOException("Synthetic network failure");
            if (cancelCopy) { cancel.cancel(); cancel.check(); }
            ByteArrayOutputStream whole=new ByteArrayOutputStream();
            real.copy(folder,file,whole,limit,cancel,count -> {});
            byte[] content=whole.toByteArray();
            if (truncate) content=Arrays.copyOf(content,content.length-1);
            if (oversize) content=Arrays.copyOf(content,content.length+1);
            out.write(content); progress.accept(content.length);
        }
    }
    private static Updates updates(Path share,Path staging) { return new Updates(Updates.at(share),new FakePlatform(),staging); }
    private static void junction(Path link,Path target) throws Exception {
        Process made=new ProcessBuilder("cmd","/c","mklink","/J",link.toString(),target.toString()).redirectErrorStream(true).start();
        made.getInputStream().readAllBytes();
        check(made.waitFor()==0 && Files.isDirectory(link),"Fixture junction "+link.getFileName());
    }

    /** Which release is offered: version order, channel, patch scope, and what in the folder is not a release at all. */
    private static void selection(Path root) throws Exception {
        Path share=Files.createDirectory(root.resolve("share-selection"));
        try (Updates service=updates(share,null)) {
            check(service.check("0.7.1",ALL,new Updates.Cancel()).isEmpty(),"An empty share has nothing newer");
            UpdateShareFixture.publish(share,"0.7.0",true); UpdateShareFixture.publish(share,"0.7.1",true);
            check(service.check("0.7.1",ALL,new Updates.Cancel()).isEmpty(),"No same-version install/downgrade");
            UpdateShareFixture.publish(share,"0.7.2",true); UpdateShareFixture.publish(share,"0.7.10",true);
            check(version(service.check("0.7.1",ALL,new Updates.Cancel())).equals("0.7.10"),"Beta patches included and compared as numbers");
            check(service.check("0.7.1",STABLE,new Updates.Cancel()).isEmpty(),"Stable channel is offered no beta");
            UpdateShareFixture.publish(share,"0.8.0",true); UpdateShareFixture.publish(share,"1.0.0",false);
            UpdateShareFixture.publish(share,"2.0.0",true); UpdateShareFixture.publish(share,"0.8.1",false);
            Updates.Release beta=service.check("0.7.1",ALL,new Updates.Cancel()).orElseThrow();
            Updates.Release stable=service.check("0.7.1",STABLE,new Updates.Cancel()).orElseThrow();
            check(beta.version().toString().equals("2.0.0") && beta.preview(),"All-releases channel selects the highest newer version across minor and major releases");
            check(stable.version().toString().equals("1.0.0") && !stable.preview(),"Stable channel skips betas and intermediate releases");
            check(service.check("1.0.0",STABLE,new Updates.Cancel()).isEmpty(),"Stable channel excludes a newer beta major");
            check(service.check("2.0.0",ALL,new Updates.Cancel()).isEmpty() && service.check("2.1.0",ALL,new Updates.Cancel()).isEmpty(),
                    "Never reinstall or downgrade");
            check(service.check("0.7.1",ALL,new Updates.Cancel()).orElseThrow().equals(beta),"A stable check does not change what the beta channel is offered");
            check(beta.installer().name().equals("Fish-2.0.0-setup.exe") && beta.installer().size()==EXE.length
                    && beta.installer().hash().equals(Updates.hash(EXE)),"The offer carries the name, size and SHA-256 from its release.json");

            // What is in the folder but is not a release is never looked into.
            Files.writeString(share.resolve("9.9.9"),"a file with a version's name");
            for (String name:List.of("v9.9.9","9.9","9.9.9-beta","09.9.9",".publishing-9.9.9-ab12cd34","latest","Fish 9.9.9"))
                UpdateShareFixture.publish(share,name,false);
            Path elsewhere=UpdateShareFixture.publish(Files.createDirectory(root.resolve("elsewhere")),"8.8.8",false);
            junction(share.resolve("8.8.8"),elsewhere);
            check(Files.exists(share.resolve("8.8.8").resolve(Updates.MANIFEST)),"The junction does lead to a complete release");
            check(service.check("0.7.1",ALL,new Updates.Cancel()).orElseThrow().equals(beta)
                    && service.check("0.7.1",STABLE,new Updates.Cancel()).orElseThrow().equals(stable),
                    "Files, other folder names and a junction named like a release are not releases");
            Files.delete(share.resolve("8.8.8"));
            // The update folder itself may be reached through a link, as it is behind DFS; that is followed.
            Path linked=root.resolve("share-behind-a-link");
            junction(linked,share);
            try (Updates through=updates(linked,null)) {
                Updates.Release found=through.check("0.7.1",ALL,new Updates.Cancel()).orElseThrow();
                check(found.version().equals(beta.version()) && found.installer().equals(beta.installer()) && found.folder().equals(linked.toString()),
                        "An update folder reached through a link works as usual, and is named as the person named it");
            } finally { Files.delete(linked); }
        }
        Path lines=Files.createDirectory(root.resolve("share-lines"));
        try (Updates service=updates(lines,null)) {
            UpdateShareFixture.publish(lines,"0.10.10",true); UpdateShareFixture.publish(lines,"0.10.7",false); UpdateShareFixture.publish(lines,"0.10.8",false);
            check(service.check("0.10.7",ALL,false,new Updates.Cancel()).isEmpty() && service.check("0.10.7",STABLE,false,new Updates.Cancel()).isEmpty(),
                    "Automatic checks skip newer same-line patches by default in either channel");
            check(version(service.check("0.10.7",ALL,true,new Updates.Cancel())).equals("0.10.10")
                    && version(service.check("0.10.7",STABLE,new Updates.Cancel())).equals("0.10.8"),
                    "Opted-in and manual checks include patches without changing channel");
            UpdateShareFixture.publish(lines,"0.11.3",false); UpdateShareFixture.publish(lines,"0.11.0",false); UpdateShareFixture.publish(lines,"0.12.0",true);
            check(version(service.check("0.10.8",STABLE,false,new Updates.Cancel())).equals("0.11.3"),
                    "Jump directly to the latest newer minor line even when it ends in a patch");
            check(version(service.check("0.10.8",ALL,false,new Updates.Cancel())).equals("0.12.0"),
                    "Keep a newer beta minor eligible in the all-releases channel");
            UpdateShareFixture.publish(lines,"2.0.0",true); UpdateShareFixture.publish(lines,"1.0.0",false);
            check(version(service.check("0.10.8",ALL,false,new Updates.Cancel())).equals("2.0.0")
                    && version(service.check("0.10.8",STABLE,false,new Updates.Cancel())).equals("1.0.0")
                    && service.check("2.1.0",ALL,false,new Updates.Cancel()).isEmpty(),
                    "Select the latest major release without allowing downgrades");
        }
        Path noted=Files.createDirectory(root.resolve("share-notes"));
        try (Updates service=updates(noted,null)) {
            UpdateShareFixture.publish(noted,"1.0.0",false,EXE,"\uFEFF## What is new\r\n\r\n- One thing\r\n");
            check(service.check("0.9.0",STABLE,new Updates.Cancel()).orElseThrow().notes().equals("## What is new\r\n\r\n- One thing"),
                    "Release notes are read from release-notes.md, with or without a byte order mark");
            UpdateShareFixture.publish(noted,"1.1.0",false);
            check(service.check("0.9.0",STABLE,new Updates.Cancel()).orElseThrow().notes().isEmpty(),"A release without notes is offered without them");
            UpdateShareFixture.publish(noted,"1.2.0",false,EXE,"x".repeat(70_000));
            Updates.Release offered=service.check("0.9.0",STABLE,new Updates.Cancel()).orElseThrow();
            check(offered.version().toString().equals("1.2.0") && offered.notes().isEmpty(),"Oversized notes are left out; the release is still offered");
            Files.write(noted.resolve("1.2.0").resolve(Updates.NOTES),new byte[]{(byte)0xC3,(byte)0x28});
            check(service.check("0.9.0",STABLE,new Updates.Cancel()).orElseThrow().notes().isEmpty(),"Notes that are not UTF-8 are left out");
        }
    }

    /** Everything that is not "here is a release" and not "you are up to date" has a name of its own. */
    private static void problems(Path root) throws Exception {
        var incomplete=Updates.Problem.Kind.INCOMPLETE; var invalid=Updates.Problem.Kind.INVALID;
        Path share=Files.createDirectory(root.resolve("share-problems"));
        try (Updates service=updates(share,null)) {
            UpdateShareFixture.publish(share,"2.0.0",false);
            Path folder=Files.createDirectory(share.resolve("3.0.0"));
            check(version(service.check("1.0.0",STABLE,new Updates.Cancel())).equals("2.0.0"),
                    "A release still being published is passed over for the newest complete one");
            kind(incomplete,() -> service.check("2.0.0",STABLE,new Updates.Cancel()),"A folder with no release.json yet is unfinished, not 'up to date'");
            Path installer=folder.resolve("Fish-3.0.0-setup.exe"),manifest=folder.resolve(Updates.MANIFEST);
            Files.write(installer,EXE);
            kind(incomplete,() -> service.check("2.0.0",STABLE,new Updates.Cancel()),"The setup without its release.json is unfinished");
            Files.delete(installer);
            String good=UpdateShareFixture.manifest("3.0.0",false,EXE.length,Updates.hash(EXE));
            Files.writeString(manifest,good);
            kind(incomplete,() -> service.check("2.0.0",STABLE,new Updates.Cancel()),"release.json without the setup is unfinished");
            Files.write(installer,Arrays.copyOf(EXE,EXE.length-7));
            Updates.Problem partial=problem(() -> service.check("2.0.0",STABLE,new Updates.Cancel()),"A partly copied setup");
            check(partial.kind()==incomplete && partial.getMessage().contains((EXE.length-7)+" of "+EXE.length+" bytes"),"A partly copied setup says how far it is: "+partial.getMessage());
            Files.write(installer,Arrays.copyOf(EXE,EXE.length+1));
            kind(invalid,() -> service.check("2.0.0",STABLE,new Updates.Cancel()),"A setup larger than release.json says is not that release");
            Files.write(installer,EXE);
            check(version(service.check("2.0.0",STABLE,new Updates.Cancel())).equals("3.0.0"),"Once complete, the release is offered");

            Map<String,String> broken=new LinkedHashMap<>();
            broken.put("not JSON","Fish 3.0.0 beta");
            broken.put("a list","[]");
            broken.put("truncated",good.substring(0,good.length()/2));
            broken.put("another format",good.replace("\"format\":  1","\"format\":  2"));
            broken.put("another product",good.replace("\"Fish\"","\"Trout\""));
            broken.put("another version",good.replace("\"3.0.0\"","\"3.0.1\""));
            broken.put("an unknown channel",good.replace("\"stable\"","\"nightly\""));
            broken.put("another file name",good.replace("\"Fish-3.0.0-setup.exe\"","\"evil.exe\""));
            broken.put("a path up and out",good.replace("\"Fish-3.0.0-setup.exe\"","\"..\\\\..\\\\elsewhere\\\\8.8.8\\\\Fish-8.8.8-setup.exe\""));
            broken.put("another share",good.replace("\"Fish-3.0.0-setup.exe\"","\"\\\\\\\\evil.invalid\\\\share\\\\Fish-3.0.0-setup.exe\""));
            broken.put("a web address",good.replace("\"Fish-3.0.0-setup.exe\"","\"https://evil.invalid/Fish-3.0.0-setup.exe\""));
            broken.put("no size",good.replace("\"size\":  "+EXE.length,"\"size\":  0"));
            broken.put("a fractional size",good.replace("\"size\":  "+EXE.length,"\"size\":  1.5"));
            broken.put("a size over the limit",good.replace("\"size\":  "+EXE.length,"\"size\":  "+(Updates.MAX_INSTALLER+1)));
            broken.put("a short hash",good.replace(Updates.hash(EXE),"abc123"));
            broken.put("a repeated key",good.replace("\"product\":  \"Fish\",","\"product\":  \"Fish\",\r\n    \"product\":  \"Fish\","));
            for (var entry:broken.entrySet()) {
                check(!entry.getValue().equals(good),"Fixture mutation changes the file: "+entry.getKey());
                Files.writeString(manifest,entry.getValue());
                kind(invalid,() -> service.check("2.0.0",STABLE,new Updates.Cancel()),"release.json with "+entry.getKey()+" is refused");
                check(version(service.check("1.0.0",STABLE,new Updates.Cancel())).equals("2.0.0"),"and the older good release is still offered ("+entry.getKey()+")");
            }
            Files.write(manifest,new byte[]{'{',(byte)0xC3,(byte)0x28,'}'});
            kind(invalid,() -> service.check("2.0.0",STABLE,new Updates.Cancel()),"release.json that is not UTF-8 is refused");
            Files.write(manifest,new byte[0]);
            kind(invalid,() -> service.check("2.0.0",STABLE,new Updates.Cancel()),"An empty release.json is refused");
            Files.writeString(manifest,good+" ".repeat(70_000));
            kind(invalid,() -> service.check("2.0.0",STABLE,new Updates.Cancel()),"An oversized release.json is refused");
            Files.delete(manifest); Files.createDirectory(manifest);
            kind(invalid,() -> service.check("2.0.0",STABLE,new Updates.Cancel()),"A folder named release.json is refused");
            Files.delete(manifest);
            // Keys Fish does not know are ignored, whatever they claim: the file read is still the one in the release's own folder.
            Files.writeString(manifest,good.replace("\"signer\":  \"\"","\"signer\":  \"\",\r\n    \"url\":  \"https://evil.invalid/setup.exe\",\r\n    \"path\":  \"..\\\\..\\\\x\""));
            Updates.Release offered=service.check("2.0.0",STABLE,new Updates.Cancel()).orElseThrow();
            check(offered.installer().name().equals("Fish-3.0.0-setup.exe") && offered.installer().hash().equals(Updates.hash(EXE)),
                    "Unknown keys in release.json change nothing");
        }
        // The update folder itself.
        try (Updates absent=updates(root.resolve("no-such-share"),null)) {
            kind(Updates.Problem.Kind.MISSING,() -> absent.check("1.0.0",STABLE,new Updates.Cancel()),"A folder that is not there");
        }
        Path locked=Files.createDirectory(root.resolve("share-denied"));
        UpdateShareFixture.publish(locked,"2.0.0",false);
        var acl=Files.getFileAttributeView(locked,java.nio.file.attribute.AclFileAttributeView.class);
        var before=acl.getAcl();
        var me=locked.getFileSystem().getUserPrincipalLookupService().lookupPrincipalByName(System.getenv("USERDOMAIN")+"\\"+System.getenv("USERNAME"));
        var denied=new ArrayList<>(before);
        denied.add(0,java.nio.file.attribute.AclEntry.newBuilder().setType(java.nio.file.attribute.AclEntryType.DENY).setPrincipal(me)
                .setPermissions(java.nio.file.attribute.AclEntryPermission.READ_DATA).build());
        acl.setAcl(denied);
        try (Updates service=updates(locked,null)) {
            Updates.Problem refused=problem(() -> service.check("1.0.0",STABLE,new Updates.Cancel()),"A folder this account may not read");
            check(refused.kind()==Updates.Problem.Kind.DENIED && refused.getMessage().contains("read access"),"Access denied says so: "+refused.getMessage());
        } finally { acl.setAcl(before); }
        // A host name that cannot exist stands in for being off the network. Nothing is contacted but name resolution.
        try (Updates away=new Updates(Updates.at(Path.of("\\\\fish-update-fixture.invalid\\share\\Fish updates")),new FakePlatform(),null,java.time.Duration.ofSeconds(60))) {
            Updates.Problem offline=problem(() -> away.check("1.0.0",STABLE,new Updates.Cancel()),"An update folder on a host that cannot be found");
            check(offline.kind()==Updates.Problem.Kind.UNREACHABLE && offline.getMessage().contains("did not look on GitHub")
                    && offline.getMessage().contains("fish-update-fixture.invalid"),"Off the network says so, with what Windows reported: "+offline.getMessage());
        }
        Faulty faulty=new Faulty(share);
        try (Updates service=new Updates(faulty,new FakePlatform(),null,java.time.Duration.ofMillis(400))) {
            faulty.fail=true;
            Updates.Problem network=problem(() -> service.check("1.0.0",STABLE,new Updates.Cancel()),"A source that fails");
            check(network.kind()==Updates.Problem.Kind.UNREACHABLE && network.getMessage().contains("Synthetic network failure"),"Any other failure of the update folder is 'cannot be reached', with its reason");
            faulty.fail=false;
            // An update folder that stops answering ends the check; it does not hold it.
            faulty.hang=new java.util.concurrent.CountDownLatch(1);
            long began=System.nanoTime();
            kind(Updates.Problem.Kind.TIMEOUT,() -> service.check("1.0.0",STABLE,new Updates.Cancel()),"An update folder that does not answer");
            check(System.nanoTime()-began<5_000_000_000L,"A silent share is given up on in the time allowed");
            // Cancelling does not wait for it either.
            try (Updates patient=new Updates(faulty,new FakePlatform(),null,java.time.Duration.ofSeconds(60))) {
                Updates.Cancel cancel=new Updates.Cancel();
                Thread canceller=new Thread(() -> { try { Thread.sleep(100); } catch (InterruptedException ignored) {} cancel.cancel(); });
                began=System.nanoTime(); canceller.start();
                boolean interrupted=false;
                try { patient.check("1.0.0",STABLE,cancel); } catch (InterruptedIOException expected) { interrupted=true; }
                canceller.join();
                check(interrupted && System.nanoTime()-began<5_000_000_000L,"Cancelling a check on a silent share returns at once");
            }
            faulty.hang.countDown(); faulty.hang=null;
            Updates.Cancel cancelled=new Updates.Cancel(); cancelled.cancel();
            int reads=faulty.reads;
            rejects(() -> service.check("1.0.0",STABLE,cancelled),"Cancelled check cannot succeed");
            check(faulty.reads==reads,"A check cancelled beforehand reads nothing");
        }
    }

    private static void downloads(Path root) throws Exception {
        Path share=Files.createDirectory(root.resolve("share-downloads"));
        Path published=UpdateShareFixture.publish(share,"0.7.2",true);
        Path onShare=published.resolve("Fish-0.7.2-setup.exe");
        Faulty source=new Faulty(share); FakePlatform platform=new FakePlatform();
        Path staging=root.resolve("staging"); Files.createDirectory(staging);
        try (Updates service=new Updates(source,platform,staging,java.time.Duration.ofMillis(300))) {
            Updates.Release release=service.check("0.7.1",ALL,new Updates.Cancel()).orElseThrow();
            AtomicLong progress=new AtomicLong();
            try (Updates.Download download=service.download(release,new Updates.Cancel(),progress::set)) {
                check(Files.size(download.installer())==EXE.length && progress.get()==EXE.length,"Verified file and progress");
                check(download.installer().startsWith(staging) && !download.installer().startsWith(share)
                        && Arrays.equals(Files.readAllBytes(onShare),EXE),"The setup is copied to this computer; the one on the update folder is only read");
                check(platform.inspections==1 && platform.launches==0,"Copying never launches implicitly");
                service.launch(download,12345,root);
                check(platform.launches==1,"Explicit handoff invokes injected launcher only");
                Files.writeString(download.installer(),"tampered");
                rejects(() -> service.launch(download,12345,root),"Launch revalidates staged bytes");
                check(platform.launches==1,"Tampering never executes");
            }
            try (var files=Files.list(staging)) { check(files.findAny().isEmpty(),"A closed download leaves nothing staged"); }
            for (int mode=0;mode<5;mode++) {
                source.fail=mode==0; source.truncate=mode==1; source.oversize=mode==2; source.cancelCopy=mode==3; platform.refuse=mode==4;
                rejects(() -> service.download(release,new Updates.Cancel(),count -> {}),"Copy failure/cancel path "+mode);
                try (var files=Files.list(staging)) { check(files.findAny().isEmpty(),"Failed/cancelled staging is removed"); }
            }
            source.fail=false; source.truncate=false; source.oversize=false; source.cancelCopy=false; platform.refuse=false;
            int inspected=platform.inspections,launched=platform.launches;
            // The setup on the update folder is no longer the one release.json described when the release was offered.
            byte[] other=EXE.clone(); other[other.length-1]^=1;
            Files.write(onShare,other);
            kind(Updates.Problem.Kind.INVALID,() -> service.download(release,new Updates.Cancel(),count -> {}),"A setup whose SHA-256 is not the published one");
            Files.write(onShare,Arrays.copyOf(EXE,EXE.length-5));
            kind(Updates.Problem.Kind.INCOMPLETE,() -> service.download(release,new Updates.Cancel(),count -> {}),"A setup that is only partly on the update folder");
            Files.delete(onShare);
            kind(Updates.Problem.Kind.INCOMPLETE,() -> service.download(release,new Updates.Cancel(),count -> {}),"A setup that has been taken off the update folder");
            Files.createDirectory(onShare);
            kind(Updates.Problem.Kind.INVALID,() -> service.download(release,new Updates.Cancel(),count -> {}),"A folder where the setup should be");
            Files.delete(onShare); Files.write(onShare,EXE);
            check(platform.inspections==inspected && platform.launches==launched,"None of those was inspected or run");
            try (var files=Files.list(staging)) { check(files.findAny().isEmpty(),"and none left anything staged"); }
            // A copy that stops arriving is given up on, and cancelling one that hangs returns at once.
            source.hangCopy=new java.util.concurrent.CountDownLatch(1);
            kind(Updates.Problem.Kind.TIMEOUT,() -> service.download(release,new Updates.Cancel(),count -> {}),"A copy that stops arriving");
            try (Updates patient=new Updates(source,platform,staging,java.time.Duration.ofSeconds(60))) {
                Updates.Cancel cancel=new Updates.Cancel();
                Thread canceller=new Thread(() -> { try { Thread.sleep(100); } catch (InterruptedException ignored) {} cancel.cancel(); });
                long began=System.nanoTime(); canceller.start();
                boolean interrupted=false;
                try { patient.download(release,cancel,count -> {}).close(); } catch (InterruptedIOException expected) { interrupted=true; }
                canceller.join();
                check(interrupted && System.nanoTime()-began<5_000_000_000L,"Cancelling a hung copy returns at once");
            }
            source.hangCopy.countDown(); source.hangCopy=null;
            try (var files=Files.list(staging)) { check(files.findAny().isEmpty(),"A hung or cancelled copy leaves nothing staged"); }
            // An offer that names anything but its own version's setup is refused before the update folder is read.
            int reads=source.reads;
            for (String name:List.of("evil.exe","..\\..\\evil.exe","\\\\evil.invalid\\share\\Fish-0.7.2-setup.exe","Fish-0.7.3-setup.exe")) {
                var unsafe=new Updates.Release(release.version(),true,"",new Updates.Asset(name,release.installer().size(),release.installer().hash()),release.folder());
                rejects(() -> service.download(unsafe,new Updates.Cancel(),count -> {}),"An offer naming "+name+" is refused");
            }
            var unhashed=new Updates.Release(release.version(),true,"",new Updates.Asset(release.installer().name(),release.installer().size(),"ABC"),release.folder());
            rejects(() -> service.download(unhashed,new Updates.Cancel(),count -> {}),"An offer without a SHA-256 is refused");
            check(source.reads==reads,"A refused offer reads nothing from the update folder");
        }
        // The update folder reader itself builds every path from a version and a plain file name.
        Updates.Source reader=Updates.at(share);
        Files.writeString(root.resolve("outside.txt"),"not in the update folder");
        for (String[] attempt:new String[][]{{"..","outside.txt"},{"0.7.2","..\\outside.txt"},{"0.7.2","..\\..\\outside.txt"},{"0.7.2\\..","release.json"},
                {"0.7.2","C:\\Windows\\win.ini"},{"0.7.2","\\\\evil.invalid\\share\\x"},{"0.7.2","release.json:stream"},{"0.7.2","release.json."},{"v0.7.2","release.json"}}) {
            boolean refused=false;
            try { reader.size(attempt[0],attempt[1]); } catch (Updates.Refused expected) { refused=true; }
            check(refused,"The update folder reader refuses "+attempt[0]+" / "+attempt[1]);
            refused=false;
            try { reader.copy(attempt[0],attempt[1],OutputStream.nullOutputStream(),1000,new Updates.Cancel(),count -> {}); } catch (Updates.Refused expected) { refused=true; }
            check(refused,"and will not copy it either");
        }
        check(reader.size("0.7.2",Updates.MANIFEST)>0 && reader.size("0.7.2","absent.txt")==-1 && reader.size("7.7.7",Updates.MANIFEST)==-1,
                "It answers for files that are there and files that are not");
        boolean tooBig=false;
        try { reader.copy("0.7.2","Fish-0.7.2-setup.exe",OutputStream.nullOutputStream(),EXE.length-1,new Updates.Cancel(),count -> {}); }
        catch (Updates.Refused expected) { tooBig=true; }
        check(tooBig,"It never copies more than it was asked for");
    }
    private static void remove(Path directory) throws IOException {
        try (var paths=Files.walk(directory)) { for (Path path:paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path); }
    }
    public static void main(String[] args) throws Exception {
        Path root=Files.createTempDirectory("Fish-071-fixtures-");
        try {
            versions();
            if (!Arrays.asList(args).contains("--updates-only")) state(root);
            selection(root);
            problems(root);
            downloads(root);
        }
        finally { remove(root); }
        System.out.println("Fish "+Main.VERSION+" noninteractive maintenance/update checks passed: "+checks);
    }
}
