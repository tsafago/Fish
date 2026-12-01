package fish.update;

import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.function.LongConsumer;
import fish.*;
import fish.install.UserInstaller;
import fish.model.*;

/** Isolated state and injected HTTP/installer fixtures; never runs a real installer. */
public final class MaintenanceSmoke {
    private static int checks;
    private static final byte[] EXE="MZ synthetic installer bytes - never executed".getBytes(StandardCharsets.UTF_8);
    private static byte[] bytes(String value) { return value.getBytes(StandardCharsets.UTF_8); }
    private static void check(boolean value,String message) { checks++; if (!value) throw new AssertionError(message); }
    @FunctionalInterface interface Operation { void run() throws Exception; }
    private static void rejects(Operation action,String message) throws Exception {
        boolean failed=false;
        try { action.run(); } catch (IOException | IllegalArgumentException e) { failed=true; }
        check(failed,message);
    }
    private static Map<String,Object> asset(String version,String name,byte[] content) {
        return new LinkedHashMap<>(Map.of("name",name,"size",content.length,"state","uploaded","digest","sha256:"+Updates.hash(content),
                "browser_download_url","https://github.com/tsafago/Fish/releases/download/v"+version+"/"+name));
    }
    public static Map<String,Object> release(String version,boolean preview) {
        return release(version,preview,EXE);
    }
    private static Map<String,Object> release(String version,boolean preview,byte[] content) {
        String installer="Fish-"+version+"-setup.exe";
        byte[] manifest=bytes(Updates.hash(content)+"  "+installer+"\r\n");
        return new LinkedHashMap<>(Map.of("draft",false,"prerelease",preview,"tag_name","v"+version,
                "html_url","https://github.com/tsafago/Fish/releases/tag/v"+version,"body","Synthetic release, not a real host capture.",
                "assets",List.of(asset(version,installer,content),asset(version,"SHA256SUMS.txt",manifest),
                        asset(version,"Fish-"+version+"-windows-x64.zip",bytes("synthetic portable metadata")))));
    }
    public static String futureVersion() {
        Updates.Version current=Updates.Version.parse(Main.VERSION);
        return current.major()+"."+current.minor()+"."+Math.incrementExact(current.patch());
    }
    private static Optional<Updates.Release> select(List<?> values,UpdateSettings.Channel channel) throws IOException {
        return Updates.select(bytes(ConfigSchema.json(values)),Updates.Version.parse("0.7.1"),channel);
    }
    private static void versions() throws Exception {
        check(Updates.Version.parse("0.7.10").compareTo(Updates.Version.parse("v0.7.2"))>0,"Numeric, not lexical version comparison");
        for (String invalid:List.of("latest","0.7","v0.7.1-beta","1.2.3.4","01.2.3","-1.0.0","9999999.1.1","1/2/3"))
            rejects(() -> Updates.Version.parse(invalid),"Reject malformed version "+invalid);
        var channel=UpdateSettings.Channel.PREVIEW_PATCHES;
        check(select(List.of(release("0.7.1",true),release("0.7.0",true)),channel).isEmpty(),"No same-version install/downgrade");
        check(select(List.of(release("0.7.2",true),release("0.7.10",true)),channel).orElseThrow().version().patch()==10,"Preview patches included and sorted");
        check(select(List.of(release("0.8.0",true),release("1.0.0",false),release("2.0.0",true),release("0.8.1",false)),channel)
                .orElseThrow().version().equals(Updates.Version.parse("2.0.0")),
                "All-releases channel selects highest newer version across minor and major releases");
        check(select(List.of(release("0.7.2",true),release("2.0.0",true)),UpdateSettings.Channel.STABLE).isEmpty(),"Stable channel excludes previews across minor/major");
        check(select(List.of(release("0.8.1",false),release("1.2.0",false),release("2.0.0",true)),UpdateSettings.Channel.STABLE)
                .orElseThrow().version().equals(Updates.Version.parse("1.2.0")),
                "Stable channel permits newer stable minor and major releases");
        for (String property:List.of("draft","html_url","tag_name","assets")) {
            Map<String,Object> malformed=release("0.7.3",true);
            malformed.put(property,switch (property) { case "draft" -> true; case "html_url" -> "https://evil.invalid/release";
                case "tag_name" -> "v0.7.3/../../evil"; default -> List.of(); });
            check(select(List.of(malformed,release("0.7.2",true)),channel).orElseThrow().version().patch()==2,"Filter ineligible "+property);
        }
        Map<String,Object> wrongAsset=release("0.7.3",true);
        var bad=asset("0.7.3","Fish-0.7.3-setup.exe",EXE); bad.put("browser_download_url","https://evil.invalid/evil.exe");
        wrongAsset.put("assets",List.of(bad));
        check(select(List.of(wrongAsset),channel).isEmpty(),"Reject wrong asset origin");
        for (String invalid:List.of("{}","[true] garbage","[{\"draft\":false,\"draft\":true}]","[1e99999999999999999]","[\"\\ud800\"]"))
            rejects(() -> Updates.select(bytes(invalid),Updates.Version.parse("0.7.1"),channel),"Reject invalid/ambiguous JSON");
        rejects(() -> Updates.select(new byte[2_000_001],Updates.Version.parse("0.7.1"),channel),"Bound JSON bytes");
        rejects(() -> new UpdateSettings(true,channel,"v0.7.2"),"Ignore key is exact numeric version");
        check(UpdateSettings.defaults().ignore("0.7.2").ignoredVersion().equals("0.7.2"),"Exact-version ignore persists");
        URI assetUrl=URI.create("https://github.com/tsafago/Fish/releases/download/v0.7.2/Fish-0.7.2-setup.exe");
        check(UpdateHttp.allowed(assetUrl,URI.create("https://release-assets.githubusercontent.com/a?signature=x")),"Allow exact GitHub CDN");
        for (String invalid:List.of("http://release-assets.githubusercontent.com/a","https://evil.invalid/a",
                "https://user@release-assets.githubusercontent.com/a","https://release-assets.githubusercontent.com:444/a",
                "https://github.com/attacker/Fish/releases/download/x/y","https://release-assets.githubusercontent.com/a#fragment"))
            check(!UpdateHttp.allowed(assetUrl,URI.create(invalid)),"Reject unsafe redirect "+invalid);
        check(!UpdateHttp.allowed(Updates.API,URI.create("https://api.github.com/repos/attacker/Fish/releases")),"API cannot redirect repository");
        URI attacker=URI.create("https://evil.invalid/setup.exe");
        check(!UpdateHttp.allowed(attacker,attacker),"Untrusted initial URL cannot approve itself");
        check(!UpdateHttp.allowed(attacker,URI.create("https://release-assets.githubusercontent.com/a")),"CDN redirect requires trusted initial origin");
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
    private static final class FakeTransport implements Updates.Transport {
        final Map<URI,byte[]> data=new HashMap<>();
        final Map<URI,List<String>> links=new HashMap<>();
        final List<URI> visited=new ArrayList<>();
        int requests;
        boolean fail,truncate,oversize,cancelDownload;
        URI cancelAfterPage;
        @Override public List<String> fetchReleasePage(URI url,OutputStream out,long limit,Updates.Cancel cancel) throws IOException {
            fetch(url,out,limit,cancel,bytes -> {});
            if (url.equals(cancelAfterPage)) cancel.cancel();
            return links.getOrDefault(url,List.of());
        }
        @Override public void fetch(URI url,OutputStream out,long limit,Updates.Cancel cancel,LongConsumer progress) throws IOException {
            cancel.check(); requests++; visited.add(url);
            if (fail) throw new IOException("Synthetic network failure");
            byte[] content=data.get(url);
            if (content==null) throw new IOException("No synthetic response for "+url);
            if (url.toString().endsWith(".exe")) {
                if (cancelDownload) { cancel.cancel(); cancel.check(); }
                if (truncate) content=Arrays.copyOf(content,content.length-1);
                if (oversize) content=Arrays.copyOf(content,content.length+1);
            }
            if (content.length>limit) throw new IOException("Synthetic bounded transport rejected oversized body");
            out.write(content); progress.accept(content.length);
        }
    }
    private static URI page(int number) {
        return number==1 ? Updates.API : URI.create(Updates.API+"&page="+number);
    }
    private static String next(String url) { return "<"+url+">; rel=\"next\""; }
    private static void pagination(Path root) throws Exception {
        var all=UpdateSettings.Channel.PREVIEW_PATCHES;
        var stable=UpdateSettings.Channel.STABLE;
        FakeTransport http=new FakeTransport(); FakePlatform platform=new FakePlatform();
        var incomplete=release("4.0.0",false);
        incomplete.put("assets",List.of());
        var draft=release("5.0.0",false);
        draft.put("draft",true);
        byte[] latest=bytes("different synthetic installer for the final stable release");
        http.data.put(page(1),bytes(ConfigSchema.json(List.of(release("0.10.7",false),draft,release("0.10.4",false)))));
        http.data.put(page(2),bytes(ConfigSchema.json(List.of(release("1.0.0",true),release("3.0.0",true),incomplete))));
        http.data.put(page(3),bytes(ConfigSchema.json(List.of(release("0.10.6",false),release("1.0.0",false,latest)))));
        String githubNext=next("https://api.github.com/repositories/123/releases?page=2&per_page=30");
        http.links.put(page(1),List.of(githubNext+", <"+page(3)+">; rel=\"last\""));
        http.links.put(page(2),List.of("<"+page(1)+">; rel=\"prev\"",next(page(3).toString())));
        http.links.put(page(3),List.of("<"+page(2)+">; rel=\"prev\""));
        check(UpdateHttp.allowed(page(2),page(2)) && !UpdateHttp.allowed(page(2),page(3)),
                "Paginated GitHub API requests are permitted, but cannot redirect even within the feed");
        Path staging=Files.createDirectory(root.resolve("paginated-staging"));
        try (Updates service=new Updates(http,platform,staging)) {
            var stableRelease=service.check("0.10.6",stable,new Updates.Cancel()).orElseThrow();
            check(stableRelease.version().toString().equals("1.0.0") && !stableRelease.preview(),"Stable client skips intermediate releases, betas, drafts and incomplete packages");
            check(http.visited.equals(List.of(page(1),page(2),page(3))),"Follow only canonical pages of the configured repository");
            var betaRelease=service.check("0.10.6",all,new Updates.Cancel()).orElseThrow();
            check(betaRelease.version().toString().equals("3.0.0") && betaRelease.preview(),"Preview opt-in chooses the highest numeric release across pages");
            check(service.check("1.0.0",stable,new Updates.Cancel()).isEmpty(),"Do not reinstall or downgrade to an older stable release");
            check(service.check("3.0.0",all,new Updates.Cancel()).isEmpty(),"Do not reinstall or downgrade an opted-in client");
            check(service.check("0.10.6",all,new Updates.Cancel()).orElseThrow().equals(betaRelease),"Preview preference is not changed by a stable check");
            check(service.check("0.10.6",stable,false,new Updates.Cancel()).orElseThrow().equals(stableRelease)
                            && service.check("0.10.6",all,false,new Updates.Cancel()).orElseThrow().equals(betaRelease),
                    "Startup scope still selects the highest eligible release across pages and channels");
            http.data.put(page(2),bytes(ConfigSchema.json(List.of(release("1.0.0",true),incomplete))));
            check(service.check("0.10.6",all,new Updates.Cancel()).orElseThrow().equals(stableRelease),
                    "Stable wins a version tie across pages");
            http.data.put(stableRelease.installer().url(),latest);
            http.data.put(stableRelease.checksums().url(),bytes(Updates.hash(latest)+"  "+stableRelease.installer().name()+"\r\n"));
            http.visited.clear();
            try (Updates.Download download=service.download(stableRelease,new Updates.Cancel(),count -> {})) {
                check(download.release().equals(stableRelease) && Arrays.equals(Files.readAllBytes(download.installer()),latest),
                        "The selected release remains paired with its own verified installer");
                check(http.visited.equals(List.of(stableRelease.checksums().url(),stableRelease.installer().url())),
                        "No intermediate version is downloaded");
                service.launch(download,12345,root);
                check(platform.launches==1,"Exactly one installer is handed to the synthetic launcher");
                    }
                    for (String invalid:List.of(
                            next("https://evil.invalid/repos/tsafago/Fish/releases?per_page=30&page=2"),
                            next("https://api.github.com/repos/other/Fish/releases?per_page=30&page=2"),
                            next("https://api.github.com@evil.invalid/repos/tsafago/Fish/releases?per_page=30&page=2"),
                            next(page(1).toString()),next(page(3).toString()),next(page(2)+"&extra=true"),
                            next(page(2)+"#fragment"),githubNext+", "+githubNext,"<malformed>; rel=\"next")) {
                        int before=http.requests;
                        http.links.put(page(1),List.of(invalid));
                        rejects(() -> service.check("0.10.6",stable,new Updates.Cancel()),"Reject unsafe/inconsistent pagination");
                        check(http.requests==before+1,"Invalid pagination is not fetched and cannot offer a partial result");
                    }
                    http.links.put(page(1),List.of(githubNext));
                    http.data.remove(page(2));
                    rejects(() -> service.check("0.10.6",stable,new Updates.Cancel()),"A failed later page cannot offer an intermediate release");
                    http.cancelAfterPage=page(1);
                    int before=http.requests;
                    rejects(() -> service.check("0.10.6",stable,new Updates.Cancel()),"Cancellation between pages cannot offer a partial result");
                    check(http.requests==before+1,"Cancelled check stops before requesting another page");
                    http.cancelAfterPage=null;
                    for (int i=1;i<=10;i++) {
                        http.data.put(page(i),bytes(ConfigSchema.json(List.of(release("0.10.7",false)))));
                        http.links.put(page(i),List.of(next(page(i+1).toString())));
                    }
                    before=http.requests;
                    rejects(() -> service.check("0.10.6",stable,new Updates.Cancel()),"An incomplete bounded scan cannot offer an intermediate release");
                    check(http.requests==before+10,"Release collection traversal is bounded");
                }
            }

            private static void patchScope() throws IOException {
                var http=new FakeTransport();
                var all=UpdateSettings.Channel.PREVIEW_PATCHES;
                var stable=UpdateSettings.Channel.STABLE;
                try (Updates service=new Updates(http,new FakePlatform())) {
                    http.data.put(Updates.API,bytes(ConfigSchema.json(List.of(release("0.10.10",true),
                            release("0.10.7",false),release("0.10.8",false)))));
                    check(service.check("0.10.7",all,false,new Updates.Cancel()).isEmpty()
                                    && service.check("0.10.7",stable,false,new Updates.Cancel()).isEmpty(),
                            "Automatic checks skip newer same-line patches by default in either channel");
                    check(service.check("0.10.7",all,true,new Updates.Cancel()).orElseThrow().version().patch()==10
                                    && service.check("0.10.7",stable,new Updates.Cancel()).orElseThrow().version().patch()==8,
                            "Opted-in and manual checks include patches without changing channel");
                    http.data.put(Updates.API,bytes(ConfigSchema.json(List.of(release("0.10.10",true),release("0.11.3",false),
                            release("0.11.0",false),release("0.12.0",true)))));
                    check(service.check("0.10.8",stable,false,new Updates.Cancel()).orElseThrow().version().equals(Updates.Version.parse("0.11.3")),
                            "Jump directly to the latest newer minor line even when it ends in a patch");
                    check(service.check("0.10.8",all,false,new Updates.Cancel()).orElseThrow().version().equals(Updates.Version.parse("0.12.0")),
                            "Keep a newer beta minor eligible in the all-releases channel");
                    http.data.put(Updates.API,bytes(ConfigSchema.json(List.of(release("0.12.0",false),release("2.0.0",true),
                            release("0.10.8",false),release("1.0.0",false),release("0.11.3",false)))));
                    check(service.check("0.10.8",all,false,new Updates.Cancel()).orElseThrow().version().major()==2
                                    && service.check("0.10.8",stable,false,new Updates.Cancel()).orElseThrow().version().major()==1
                                    && service.check("2.1.0",all,false,new Updates.Cancel()).isEmpty(),
                            "Select the latest major release without allowing downgrades");
                }
    }
    private static final class FakePlatform implements Updates.Platform {
        int inspections,launches; boolean refuse;
        @Override public void inspectAndMark(Path file) throws IOException {
            inspections++; if (refuse) throw new IOException("Synthetic signature/policy rejection");
        }
        @Override public void launch(Path file,String hash,long pid,Path directory) { launches++; }
    }
    private static void downloads(Path root) throws Exception {
        Updates.Release release=select(List.of(release("0.7.2",true)),UpdateSettings.Channel.PREVIEW_PATCHES).orElseThrow();
        FakeTransport http=new FakeTransport(); FakePlatform platform=new FakePlatform();
        http.data.put(Updates.API,bytes(ConfigSchema.json(List.of(release("0.7.2",true)))));
        http.data.put(release.installer().url(),EXE);
        http.data.put(release.checksums().url(),bytes(Updates.hash(EXE)+"  "+release.installer().name()+"\r\n"));
        Path staging=root.resolve("staging"); Files.createDirectory(staging);
        try (Updates service=new Updates(http,platform,staging)) {
            check(service.check("0.7.1",UpdateSettings.Channel.PREVIEW_PATCHES,new Updates.Cancel()).orElseThrow().equals(release),"Production check uses injected public feed");
            AtomicLong progress=new AtomicLong();
            try (Updates.Download download=service.download(release,new Updates.Cancel(),progress::set)) {
                check(Files.size(download.installer())==EXE.length && progress.get()==EXE.length,"Verified file and progress");
                check(platform.inspections==1 && platform.launches==0,"Download never launches implicitly");
                service.launch(download,12345,root);
                check(platform.launches==1,"Explicit handoff invokes injected launcher only");
                Files.writeString(download.installer(),"tampered");
                rejects(() -> service.launch(download,12345,root),"Launch revalidates staged bytes");
                check(platform.launches==1,"Tampering never executes");
            }
            for (int mode=0;mode<5;mode++) {
                http.fail=mode==0; http.truncate=mode==1; http.oversize=mode==2; http.cancelDownload=mode==3; platform.refuse=mode==4;
                rejects(() -> service.download(release,new Updates.Cancel(),count -> {}),"Download failure/cancel path "+mode);
                try (var files=Files.list(staging)) { check(files.findAny().isEmpty(),"Failed/cancelled staging is removed"); }
            }
            http.fail=false; http.truncate=false; http.oversize=false; http.cancelDownload=false; platform.refuse=false;
            byte[] manifest=http.data.get(release.checksums().url()).clone(); manifest[0]^=1; http.data.put(release.checksums().url(),manifest);
            rejects(() -> service.download(release,new Updates.Cancel(),count -> {}),"Checksum file hash mismatch is rejected");
            int before=http.requests;
            var unsafe=new Updates.Release(release.version(),release.tag(),true,URI.create("https://evil.invalid/"),release.notes(),release.installer(),release.checksums());
            rejects(() -> service.download(unsafe,new Updates.Cancel(),count -> {}),"Wrong origin is rejected before network");
            check(http.requests==before,"Invalid release triggers no download");
            Updates.Cancel cancelled=new Updates.Cancel(); cancelled.cancel();
            rejects(() -> service.check("0.7.1",UpdateSettings.Channel.PREVIEW_PATCHES,cancelled),"Cancelled check cannot succeed");
        }
    }
    private static void remove(Path directory) throws IOException {
        try (var paths=Files.walk(directory)) { for (Path path:paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path); }
    }
    public static void main(String[] args) throws Exception {
        Path root=Files.createTempDirectory("Fish-071-fixtures-");
        try {
            versions();
            patchScope();
            if (!Arrays.asList(args).contains("--updates-only")) state(root);
            downloads(root);
            pagination(root);
        }
        finally { remove(root); }
        System.out.println("Fish "+Main.VERSION+" noninteractive maintenance/update checks passed: "+checks);
    }
}
