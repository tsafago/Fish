package fish.update;

import java.io.*;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.*;
import java.nio.charset.*;
import java.nio.file.*;
import java.security.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongConsumer;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import fish.model.UpdateSettings;

/**
 * Where Fish gets its updates. Normally that is the releases of its GitHub repository. A person can instead give
 * Fish an update folder, on the computer or on a network; then only that folder is read, and a folder that cannot
 * be reached is reported as such and never answered from GitHub.
 *
 * In a folder, a release is a folder named by its version that holds the setup program, a release.json describing
 * it and, optionally, release-notes.md. Every path is built here from the version alone: nothing in those files can
 * name another file, folder or address. From either place the setup program is copied to this computer, checked
 * against its published size and SHA-256 and inspected before anything is run.
 */
public final class Updates implements AutoCloseable {
    private static final String RELEASES_PATH="/repos/tsafago/Fish/releases", PAGE_QUERY="per_page=30";
    public static final URI API=URI.create("https://api.github.com"+RELEASES_PATH+"?"+PAGE_QUERY);
    public static final URI WEBSITE=URI.create("https://github.com/tsafago/Fish/releases");
    public static final String MANIFEST="release.json",NOTES="release-notes.md";
    public static final long MAX_INSTALLER=128L*1024*1024;
    private static final int MAX_RELEASE_JSON=2_000_000, MAX_RELEASE_PAGES=10, MAX_LINK_LENGTH=8192;
    private static final int MAX_MANIFEST=65536,MAX_NOTES=65536,MAX_NOTE_CHARS=20000,MAX_CANDIDATES=16;
    private static final List<URI> RELEASE_PAGES=IntStream.rangeClosed(1,MAX_RELEASE_PAGES)
            .mapToObj(page -> page==1 ? API : URI.create(API+"&page="+page)).toList();
    private static final Pattern PAGE_LINK=Pattern.compile("\\G\\s*(?:^|,)\\s*<([^<>]+)>\\s*;\\s*rel=\"([a-z]+)\"\\s*");
    private static final String NUMBER="(0|[1-9][0-9]{0,5})";
    private static final String FOLDER=NUMBER+"\\."+NUMBER+"\\."+NUMBER;
    public record Version(int major,int minor,int patch) implements Comparable<Version> {
        public Version {
            if (major<0 || minor<0 || patch<0 || major>999999 || minor>999999 || patch>999999)
                throw new IllegalArgumentException("Invalid update version.");
        }
        public static Version parse(String text) {
            if (!text.matches("v?"+FOLDER)) throw new IllegalArgumentException("Expected numeric X.Y.Z update version.");
            String[] parts=(text.startsWith("v") ? text.substring(1) : text).split("\\.");
            return new Version(Integer.parseInt(parts[0]),Integer.parseInt(parts[1]),Integer.parseInt(parts[2]));
        }
        @Override public int compareTo(Version value) {
            int result=Integer.compare(major,value.major);
            if (result==0) result=Integer.compare(minor,value.minor);
            return result==0 ? Integer.compare(patch,value.patch) : result;
        }
        public boolean sameReleaseLine(Version value) { return major==value.major && minor==value.minor; }
        @Override public String toString() { return major+"."+minor+"."+patch; }
    }
    /** True for the only folder names ever looked into: a version written exactly as X.Y.Z. */
    static boolean releaseFolder(String name) { return name.matches(FOLDER); }
    public static String installerName(Version version) { return "Fish-"+version+"-setup.exe"; }
    /** A file of a release. {@code url} is where GitHub publishes it; a file in an update folder has none. */
    public record Asset(String name,URI url,long size,String hash) {
        public Asset(String name,long size,String hash) { this(name,null,size,hash); }
    }
    /**
     * A release Fish may offer. One from GitHub has its tag, its page and its checksum file; one from an update
     * folder has none of those and names the folder it was found in instead.
     */
    public record Release(Version version,String tag,boolean preview,URI url,String notes,Asset installer,Asset checksums,String folder) {
        public Release(Version version,String tag,boolean preview,URI url,String notes,Asset installer,Asset checksums) {
            this(version,tag,preview,url,notes,installer,checksums,null);
        }
        public Release(Version version,boolean preview,String notes,Asset installer,String folder) {
            this(version,null,preview,null,notes,installer,null,Objects.requireNonNull(folder));
        }
        public boolean fromFolder() { return folder!=null; }
    }
    public record Download(Release release,Path directory,Path installer) implements AutoCloseable {
        @Override public void close() throws IOException {
            Files.deleteIfExists(installer.resolveSibling(installer.getFileName()+".part"));
            Files.deleteIfExists(installer);
            Files.deleteIfExists(directory);
        }
    }
    public static final class Cancel {
        private String reason;
        private Runnable abort;
        public synchronized void check() throws InterruptedIOException {
            if (reason!=null || Thread.currentThread().isInterrupted())
                throw new InterruptedIOException(reason==null ? "Update cancelled." : reason);
        }
        public void cancel() { cancel("Update cancelled."); }
        synchronized void cancel(String message) { if (reason==null) reason=message; if (abort!=null) abort.run(); abort=null; }
        synchronized void abortWith(Runnable action) throws InterruptedIOException {
            abort=action;
            if (reason!=null) { action.run(); check(); }
        }
        synchronized void detach() { abort=null; }
    }
    /** Why a check of, or a copy from, an update folder did not finish. None of these is ever reported as "up to date". */
    public static final class Problem extends IOException {
        public enum Kind {
            /** The folder could not be reached: off its network, or its server is down. */ UNREACHABLE,
            /** Windows would not let this account read the folder. */ DENIED,
            /** The place answered, but the update folder is not in it. */ MISSING,
            /** The folder stopped answering. */ TIMEOUT,
            /** A newer release is there but not all of it has been copied yet. */ INCOMPLETE,
            /** A newer release is there but its files are not what they should be. */ INVALID
        }
        private final Kind kind;
        private final String headline;
        Problem(Kind kind,String headline,String message,Throwable cause) {
            super(message,cause); this.kind=kind; this.headline=headline;
        }
        public Kind kind() { return kind; }
        /** One short line for the place a status is shown; the message has the detail. */
        public String headline() { return headline; }
    }
    /** Thrown by a source for a file it will not hand over: a link, a folder, or more bytes than allowed. */
    public static final class Refused extends IOException {
        public Refused(String message) { super(message); }
    }
    /** How GitHub is reached. Fixtures answer from memory. */
    public interface Transport extends AutoCloseable {
        void fetch(URI url,OutputStream target,long limit,Cancel cancel,LongConsumer progress) throws IOException;
        default List<String> fetchReleasePage(URI url,OutputStream target,long limit,Cancel cancel) throws IOException {
            fetch(url,target,limit,cancel,bytes -> {});
            return List.of();
        }
        @Override default void close() {}
    }
    /** An update folder as Fish reads it. Fish opens the folder a person chose; fixtures may supply their own. */
    public interface Source extends AutoCloseable {
        /** How the place is named in messages. */
        default String place() { return "the update folder"; }
        /** Names of the real folders directly inside it that are named like a version. */
        List<String> folders() throws IOException;
        /** Size in bytes of a file in one of those folders, or -1 when it is not there. */
        long size(String folder,String file) throws IOException;
        /** Copies that file, at most {@code limit} bytes, reporting the running total. */
        void copy(String folder,String file,OutputStream target,long limit,Cancel cancel,LongConsumer progress) throws IOException;
        @Override default void close() {}
    }
    public interface Platform {
        void inspectAndMark(Path installer) throws IOException;
        void launch(Path installer,String hash,long pid,Path dataDirectory) throws IOException;
    }
    /** Reads releases from a folder laid out as an update folder is. */
    public static Source at(Path folder) { return new UpdateShare(folder); }
    /** A service that looks nowhere: for the build's warm-up run, which must not depend on a network. */
    public static Updates detached() { return new Updates(null,null,new UpdateSupport(),null,Duration.ofSeconds(20)); }

    private final Transport transport;
    /** Set by fixtures: every check reads this source, whatever folder the settings name. */
    private final Source pinned;
    private final Platform platform;
    private final Path stagingRoot;
    private final Duration patience;
    private final ExecutorService readers=Executors.newCachedThreadPool(task -> {
        Thread thread=new Thread(task,"Fish update folder");
        thread.setDaemon(true);
        return thread;
    });
    private Updates(Transport transport,Source pinned,Platform platform,Path stagingRoot,Duration patience) {
        this.transport=transport; this.pinned=pinned; this.platform=Objects.requireNonNull(platform);
        this.stagingRoot=stagingRoot; this.patience=Objects.requireNonNull(patience);
    }
    /** GitHub through {@code transport}, and whichever update folder the settings name. */
    public Updates(Transport transport,Platform platform) { this(transport,platform,null); }
    public Updates(Transport transport,Platform platform,Path stagingRoot) { this(transport,platform,stagingRoot,Duration.ofSeconds(20)); }
    public Updates(Transport transport,Platform platform,Path stagingRoot,Duration patience) {
        this(Objects.requireNonNull(transport),null,platform,stagingRoot,patience);
    }
    /** For fixtures: this one update folder, always. */
    public Updates(Source source,Platform platform) { this(source,platform,null); }
    public Updates(Source source,Platform platform,Path stagingRoot) { this(source,platform,stagingRoot,Duration.ofSeconds(20)); }
    /** {@code patience} is how long a whole folder check may take, and a third of how long a copy may go without a byte. */
    public Updates(Source source,Platform platform,Path stagingRoot,Duration patience) {
        this(null,Objects.requireNonNull(source),platform,stagingRoot,patience);
    }
    /** Fixture runs (-Dfish.testMode=true) look nowhere: neither on GitHub nor in a real folder. */
    public Updates() { this(Boolean.getBoolean("fish.testMode") ? null : new UpdateHttp(),null,new UpdateSupport(),null,Duration.ofSeconds(20)); }

    /** The source a check reads: null for GitHub, otherwise the update folder. */
    private Source source(String folder) throws IOException {
        if (pinned!=null) return pinned;
        if (transport==null) throw new IOException("This run of Fish does not look for updates.");
        if (folder==null || folder.isEmpty()) return null;
        try {
            if (UpdateSettings.isFolderPath(folder)) return new UpdateShare(Path.of(folder));
        } catch (InvalidPathException ignored) {}
        throw new Problem(Problem.Kind.MISSING,"The update folder setting is not a folder.",
                "Fish is set to take updates from `"+folder+"`, which is not the full path of a folder. "+ONLY,null);
    }
    private static final String ONLY="Fish is set to take updates from this folder only, so it did not look on GitHub.";

    public Optional<Release> check(String current,UpdateSettings.Channel channel,Cancel cancel) throws IOException {
        return check(current,channel,true,"",cancel);
    }
    public Optional<Release> check(String current,UpdateSettings.Channel channel,boolean includePatches,Cancel cancel) throws IOException {
        return check(current,channel,includePatches,"",cancel);
    }
    /**
     * The newest release above {@code current} that the channel allows, from the update folder {@code folder} when
     * one is given and from GitHub when it is empty. The two are never mixed.
     */
    public Optional<Release> check(String current,UpdateSettings.Channel channel,boolean includePatches,String folder,Cancel cancel) throws IOException {
        Source source=source(folder);
        return source==null ? published(current,channel,includePatches,cancel) : found(source,current,channel,includePatches,cancel);
    }
    /** How many releases an update folder holds, read the way a check reads it. Fails as a check would. */
    public int releases(String folder,Cancel cancel) throws IOException {
        Source source=source(folder);
        if (source==null) throw new IllegalArgumentException("No update folder was given.");
        int count=0;
        for (String name:ask(source,source::folders,System.nanoTime()+patience.toNanos(),cancel)) if (releaseFolder(name)) count++;
        return count;
    }

    // ---------------------------------------------------------------- GitHub

    private Optional<Release> published(String current,UpdateSettings.Channel channel,boolean includePatches,Cancel cancel) throws IOException {
        Version installed=Version.parse(current);
        Release newest=null;
        for (int index=0;index<RELEASE_PAGES.size();index++) {
            cancel.check();
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            List<String> links=transport.fetchReleasePage(RELEASE_PAGES.get(index),out,MAX_RELEASE_JSON,cancel);
            cancel.check();
            Release candidate=select(out.toByteArray(),installed,channel,includePatches).orElse(null);
            if (preferred(candidate,newest)) newest=candidate;
            boolean more=hasNextPage(links,index+2);
            cancel.check();
            if (!more) return Optional.ofNullable(newest);
        }
        throw new IOException("Too many GitHub release pages to check for the latest Fish.");
    }
    static boolean isReleasePage(URI url) { return RELEASE_PAGES.contains(url); }

    private static boolean hasNextPage(List<String> links,int nextPage) throws IOException {
        boolean found=false;
        int remaining=MAX_LINK_LENGTH;
        for (String link:links) {
            remaining-=link.length();
            if (remaining<0) throw new IOException("GitHub release pagination headers exceed their size limit.");
            var matcher=PAGE_LINK.matcher(link);
            int end=0;
            while (matcher.find()) {
                end=matcher.end();
                if (!matcher.group(2).equals("next")) continue;
                URI next;
                try { next=URI.create(matcher.group(1)); }
                catch (IllegalArgumentException ex) { throw new IOException("Invalid GitHub release pagination.",ex); }
                String path=next.getRawPath(),query=next.getRawQuery(),page="page="+nextPage;
                // GitHub may link by numeric repository ID. Use only its page number, never its URL.
                if (found || !"https".equals(next.getScheme()) || !"api.github.com".equals(next.getRawAuthority())
                        || next.getRawFragment()!=null || path==null
                        || !(path.equals(RELEASES_PATH) || path.matches("/repositories/[1-9][0-9]{0,19}/releases"))
                        || !(Objects.equals(query,PAGE_QUERY+"&"+page) || Objects.equals(query,page+"&"+PAGE_QUERY)))
                    throw new IOException("Invalid GitHub release pagination.");
                found=true;
            }
            if (end==0 || end!=link.length()) throw new IOException("Invalid GitHub release pagination headers.");
        }
        return found;
    }
    private static boolean preferred(Release candidate,Release newest) {
        return candidate!=null && (newest==null || candidate.version.compareTo(newest.version)>0
                || candidate.version.equals(newest.version) && newest.preview && !candidate.preview);
    }
    public static Optional<Release> select(byte[] json,Version current,UpdateSettings.Channel channel) throws IOException {
        return select(json,current,channel,true);
    }
    private static Optional<Release> select(byte[] json,Version current,UpdateSettings.Channel channel,boolean includePatches) throws IOException {
        if (json.length>MAX_RELEASE_JSON) throw new IOException("Release JSON exceeds its size limit.");
        Object parsed=Json.parse(utf8(json));
        if (!(parsed instanceof List<?> list) || list.size()>100) throw new IOException("Invalid GitHub release list.");
        Release newest=null;
        for (Object value:list) {
            try {
                Release release=release(value);
                Version version=release.version;
                if (version.compareTo(current)<=0) continue;
                if (!includePatches && version.sameReleaseLine(current)) continue;
                if (release.preview && channel!=UpdateSettings.Channel.PREVIEW_PATCHES) continue;
                if (preferred(release,newest)) newest=release;
            } catch (IllegalArgumentException | ArithmeticException e) {
                fish.Log.detail(Updates.class,"Ignored ineligible release: "+e.getMessage());
            }
        }
        return Optional.ofNullable(newest);
    }
    private static String utf8(byte[] bytes) throws IOException {
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
    }
    private static Map<?,?> object(Object value) {
        if (!(value instanceof Map<?,?> map)) throw new IllegalArgumentException("Expected object.");
        return map;
    }
    private static String text(Map<?,?> map,String key) {
        if (!(map.get(key) instanceof String value)) throw new IllegalArgumentException("Missing release field: "+key);
        return value;
    }
    private static boolean flag(Map<?,?> map,String key) {
        if (!(map.get(key) instanceof Boolean value)) throw new IllegalArgumentException("Invalid release flag.");
        return value;
    }
    private static Release release(Object value) {
        Map<?,?> map=object(value);
        if (flag(map,"draft")) throw new IllegalArgumentException("Draft.");
        String tag=text(map,"tag_name"); Version version=Version.parse(tag);
        URI url=URI.create("https://github.com/tsafago/Fish/releases/tag/"+tag);
        if (!url.toString().equals(text(map,"html_url"))) throw new IllegalArgumentException("Wrong release origin.");
        if (!(map.get("assets") instanceof List<?> assets) || assets.size()>64) throw new IllegalArgumentException("Invalid asset list.");
        Map<String,Asset> indexed=new HashMap<>();
        for (Object entry:assets) {
            Map<?,?> data=object(entry);
            String name=text(data,"name");
            if (!name.equals(installerName(version)) && !name.equals("SHA256SUMS.txt")
                    && !name.equals("Fish-"+version+"-windows-x64.zip")) continue;
            if (!(data.get("size") instanceof BigDecimal size)) throw new IllegalArgumentException("Missing asset size.");
            long length=size.longValueExact();
            String hash=text(data,"digest");
            if (!hash.matches("sha256:[a-f0-9]{64}") || length<1 || length>MAX_INSTALLER
                    || !text(data,"state").equals("uploaded")) throw new IllegalArgumentException("Invalid asset metadata.");
            URI asset=URI.create("https://github.com/tsafago/Fish/releases/download/"+tag+"/"+name);
            if (!asset.toString().equals(text(data,"browser_download_url"))) throw new IllegalArgumentException("Wrong asset origin.");
            if (indexed.put(name,new Asset(name,asset,length,hash.substring(7)))!=null)
                throw new IllegalArgumentException("Duplicate release asset.");
        }
        Asset installer=indexed.get(installerName(version)),checksums=indexed.get("SHA256SUMS.txt");
        if (installer==null || checksums==null || checksums.size>32768 || !indexed.containsKey("Fish-"+version+"-windows-x64.zip"))
            throw new IllegalArgumentException("Missing matching Windows x64 installer/checksums.");
        String notes=map.get("body") instanceof String body ? body : "";
        return new Release(version,tag,flag(map,"prerelease"),url,notes.substring(0,Math.min(notes.length(),MAX_NOTE_CHARS)),installer,checksums);
    }
    private byte[] read(URI url,int limit,Cancel cancel) throws IOException {
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        transport.fetch(url,out,limit,cancel,bytes -> {});
        if (out.size()>limit) throw new IOException("Update metadata exceeds its size limit.");
        cancel.check(); return out.toByteArray();
    }
    private void downloaded(Release release,Path partial,Cancel cancel,LongConsumer progress) throws IOException {
        if (transport==null) throw new IOException("This run of Fish does not look for updates.");
        byte[] manifest=read(release.checksums.url,32768,cancel);
        if (manifest.length!=release.checksums.size || !hash(manifest).equals(release.checksums.hash))
            throw new IOException("Release checksum file failed its published size/SHA-256 check.");
        Map<String,String> hashes=new HashMap<>();
        for (String line:utf8(manifest).split("\\R")) {
            if (line.isBlank()) continue;
            if (!line.matches("[a-fA-F0-9]{64} [ *][A-Za-z0-9][A-Za-z0-9._-]{0,100}"))
                throw new IOException("Invalid release checksum line.");
            if (hashes.put(line.substring(66),line.substring(0,64).toLowerCase(Locale.ROOT))!=null)
                throw new IOException("Duplicate release checksum filename.");
        }
        if (!release.installer.hash.equals(hashes.get(release.installer.name)))
            throw new IOException("Installer SHA-256 disagrees with SHA256SUMS.txt.");
        try (OutputStream out=Files.newOutputStream(partial,StandardOpenOption.CREATE_NEW)) {
            transport.fetch(release.installer.url,out,release.installer.size,cancel,progress);
        }
        cancel.check();
        verify(partial,release.installer);
    }

    // ---------------------------------------------------------------- an update folder

    /**
     * The newest complete release above {@code current} that the channel allows. A newer folder that is unfinished
     * or damaged is passed over for an older good one; when there is no good one, its problem is thrown rather than
     * calling Fish up to date.
     */
    private Optional<Release> found(Source source,String current,UpdateSettings.Channel channel,boolean includePatches,Cancel cancel) throws IOException {
        Version installed=Version.parse(current);
        long deadline=System.nanoTime()+patience.toNanos();
        List<Version> newer=new ArrayList<>();
        for (String name:ask(source,source::folders,deadline,cancel)) {
            if (!releaseFolder(name)) continue;
            Version version=Version.parse(name);
            if (version.compareTo(installed)>0 && (includePatches || !version.sameReleaseLine(installed))) newer.add(version);
        }
        newer.sort(Comparator.reverseOrder());
        Problem passed=null;
        for (Version version:newer.subList(0,Math.min(newer.size(),MAX_CANDIDATES))) {
            cancel.check();
            try {
                Release release=describe(source,version,deadline,cancel);
                if (release.preview && channel!=UpdateSettings.Channel.PREVIEW_PATCHES) continue;
                if (passed!=null) fish.Log.info(Updates.class,"Offering Fish "+version+" instead of a newer release: "+passed.getMessage());
                return Optional.of(new Release(version,release.preview,notes(source,version,deadline,cancel),release.installer,release.folder));
            } catch (Problem problem) {
                if (problem.kind!=Problem.Kind.INCOMPLETE && problem.kind!=Problem.Kind.INVALID) throw problem;
                fish.Log.detail(Updates.class,"Passed over in the update folder: "+problem.getMessage());
                if (passed==null) passed=problem;
            }
        }
        if (passed!=null) throw passed;
        return Optional.empty();
    }

    @FunctionalInterface private interface Read<T> { T get() throws IOException; }
    /** A folder that has stopped answering must not hold a check up: when time runs out, or the check is cancelled, the read is left behind. */
    private <T> T ask(Source source,Read<T> read,long deadline,Cancel cancel) throws IOException {
        cancel.check();
        CompletableFuture<T> answer=new CompletableFuture<>();
        start(() -> {
            try { answer.complete(read.get()); }
            catch (Throwable e) { answer.completeExceptionally(e); }
        });
        cancel.abortWith(() -> answer.completeExceptionally(new CancellationException()));
        try {
            return answer.get(Math.max(1,deadline-System.nanoTime()),TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            throw unanswered(source);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Update cancelled.");
        } catch (CancellationException e) {
            cancel.check();
            throw new InterruptedIOException("Update cancelled.");
        } catch (ExecutionException e) {
            cancel.check();
            throw failure(source,e.getCause());
        } finally { cancel.detach(); }
    }
    private void start(Runnable work) throws IOException {
        try { readers.execute(work); }
        catch (RejectedExecutionException e) { throw new InterruptedIOException("Update cancelled."); }
    }
    private byte[] small(Source source,String folder,String file,int limit,long deadline,Cancel cancel) throws IOException {
        return ask(source,() -> {
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            source.copy(folder,file,out,limit,cancel,count -> {});
            return out.toByteArray();
        },deadline,cancel);
    }
    /** What release.json says about one version, once the setup program it describes is there in full. */
    private Release describe(Source source,Version version,long deadline,Cancel cancel) throws IOException {
        String folder=version.toString(),installer=installerName(version);
        try {
            long length=ask(source,() -> source.size(folder,MANIFEST),deadline,cancel);
            if (length<0) throw incomplete(version,"its "+MANIFEST+" has not been copied yet");
            if (length==0 || length>MAX_MANIFEST) throw invalid(version,"its "+MANIFEST+" is empty or too large");
            Release release;
            try { release=manifest(small(source,folder,MANIFEST,MAX_MANIFEST,deadline,cancel),version,source.place()); }
            catch (IllegalArgumentException | ArithmeticException | CharacterCodingException e) {
                throw invalid(version,"its "+MANIFEST+" is not valid ("+(e.getMessage()==null ? "it is not UTF-8 text" : e.getMessage())+")");
            }
            long present=ask(source,() -> source.size(folder,installer),deadline,cancel);
            if (present<0) throw incomplete(version,installer+" has not been copied yet");
            if (present<release.installer.size)
                throw incomplete(version,installer+" is still being copied ("+present+" of "+release.installer.size+" bytes)");
            if (present>release.installer.size) throw invalid(version,installer+" is not the file its "+MANIFEST+" describes");
            return release;
        } catch (Problem problem) {
            throw within(version,problem);
        } catch (Refused refused) {
            throw invalid(version,refused.getMessage());
        }
    }
    /** Trouble inside one release's folder says nothing about the update folder as a whole. */
    private static Problem within(Version version,Problem problem) {
        if (problem.kind==Problem.Kind.DENIED) return invalid(version,"Windows denied access to its files");
        if (problem.kind==Problem.Kind.MISSING) return incomplete(version,"its files are not all there");
        return problem;
    }
    private static Release manifest(byte[] json,Version version,String place) throws IOException {
        Object parsed;
        try { parsed=Json.parse(text(json)); }
        catch (CharacterCodingException e) { throw e; }
        catch (IOException e) { throw new IllegalArgumentException("it is not well-formed JSON"); }
        if (!(parsed instanceof Map<?,?> map)) throw new IllegalArgumentException("it is not a JSON object");
        if (!(map.get("format") instanceof BigDecimal format) || format.compareTo(BigDecimal.ONE)!=0)
            throw new IllegalArgumentException("format is not 1");
        if (!"Fish".equals(map.get("product"))) throw new IllegalArgumentException("product is not Fish");
        if (!version.toString().equals(map.get("version"))) throw new IllegalArgumentException("version is not "+version+", the name of its folder");
        boolean preview;
        if ("beta".equals(map.get("channel"))) preview=true;
        else if ("stable".equals(map.get("channel"))) preview=false;
        else throw new IllegalArgumentException("channel is neither stable nor beta");
        String installer=installerName(version);
        if (!installer.equals(map.get("installer"))) throw new IllegalArgumentException("installer is not "+installer);
        if (!(map.get("size") instanceof BigDecimal size)) throw new IllegalArgumentException("size is missing");
        long length;
        try { length=size.longValueExact(); }
        catch (ArithmeticException e) { throw new IllegalArgumentException("size is not a whole number"); }
        if (length<1 || length>MAX_INSTALLER) throw new IllegalArgumentException("size is outside 1 to "+MAX_INSTALLER+" bytes");
        if (!(map.get("sha256") instanceof String hash) || !hash.matches("[A-Fa-f0-9]{64}"))
            throw new IllegalArgumentException("sha256 is not 64 hexadecimal digits");
        return new Release(version,preview,"",new Asset(installer,length,hash.toLowerCase(Locale.ROOT)),place);
    }
    /** Release notes are a courtesy: a release without readable ones is still offered. */
    private String notes(Source source,Version version,long deadline,Cancel cancel) throws InterruptedIOException {
        String folder=version.toString();
        try {
            long length=ask(source,() -> source.size(folder,NOTES),deadline,cancel);
            if (length<=0) return "";
            if (length>MAX_NOTES) throw new Refused(NOTES+" is larger than "+MAX_NOTES+" bytes");
            String notes=text(small(source,folder,NOTES,MAX_NOTES,deadline,cancel)).strip();
            return notes.substring(0,Math.min(notes.length(),MAX_NOTE_CHARS));
        } catch (InterruptedIOException e) {
            throw e;
        } catch (IOException e) {
            fish.Log.detail(Updates.class,"Release notes for Fish "+version+" were not shown: "+e.getMessage());
            return "";
        }
    }
    /** Strict UTF-8, with or without a byte order mark. */
    private static String text(byte[] bytes) throws CharacterCodingException {
        String text=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
    }

    private static String place(Source source) { return "`"+source.place()+"`"; }
    private Problem unanswered(Source source) {
        return new Problem(Problem.Kind.TIMEOUT,"The update folder did not answer.",
                "The update folder, "+place(source)+", did not answer within "+patience.toSeconds()
                        +" seconds. Check the network connection and try again. "+ONLY,null);
    }
    private static IOException failure(Source source,Throwable cause) {
        if (cause instanceof Problem || cause instanceof Refused || cause instanceof InterruptedIOException) return (IOException)cause;
        if (cause instanceof AccessDeniedException)
            return new Problem(Problem.Kind.DENIED,"This account cannot read the update folder.",
                    "Windows did not let this account read the update folder, "+place(source)
                            +". Ask whoever looks after that folder for read access. "+ONLY,cause);
        if (cause instanceof NoSuchFileException)
            return new Problem(Problem.Kind.MISSING,"The update folder was not found.",
                    "The update folder, "+place(source)+", was not found. It may have been moved or renamed. "+ONLY,cause);
        if (cause instanceof IOException e) {
            String reason=e instanceof FileSystemException file && file.getReason()!=null ? file.getReason() : e.getMessage();
            return new Problem(Problem.Kind.UNREACHABLE,"The update folder cannot be reached.",
                    "Fish could not reach its update folder, "+place(source)+". If it is on a network, connect to that network and check again. "
                            +ONLY+(reason==null || reason.isBlank() ? "" : " Windows reported: "+reason+"."),cause);
        }
        if (cause instanceof RuntimeException e) throw e;
        if (cause instanceof Error e) throw e;
        return new IOException(cause);
    }
    private static Problem incomplete(Version version,String detail) {
        return new Problem(Problem.Kind.INCOMPLETE,"Fish "+version+" is not completely published yet.",
                "Fish "+version+" is in the update folder but is not completely published yet: "+detail
                        +". Nothing was changed. Check again in a few minutes; if it stays this way, tell whoever publishes updates there.",null);
    }
    private static Problem invalid(Version version,String detail) {
        return new Problem(Problem.Kind.INVALID,"Fish "+version+" in the update folder cannot be used.",
                "Fish "+version+" in the update folder cannot be used: "+detail
                        +". Nothing was changed or run. Tell whoever publishes updates there, so the release can be published again.",null);
    }
    private void copied(Source source,Release release,Path partial,Cancel cancel,LongConsumer progress) throws IOException {
        Asset installer=release.installer;
        try (OutputStream out=Files.newOutputStream(partial,StandardOpenOption.CREATE_NEW)) {
            copy(source,release.version.toString(),installer.name,out,installer.size,cancel,progress);
        } catch (Problem problem) {
            throw within(release.version,problem);
        } catch (Refused refused) {
            throw invalid(release.version,refused.getMessage());
        }
        cancel.check();
        long copied=Files.size(partial);
        if (copied<installer.size)
            throw incomplete(release.version,installer.name+" is still being copied ("+copied+" of "+installer.size+" bytes)");
        if (copied!=installer.size || !hash(partial).equals(installer.hash))
            throw invalid(release.version,installer.name+" does not match the size and SHA-256 in its "+MANIFEST);
    }
    /** The copy runs beside this thread, so cancelling, or a folder that has gone quiet, ends the wait at once. */
    private void copy(Source source,String folder,String file,OutputStream target,long limit,Cancel cancel,LongConsumer progress) throws IOException {
        AtomicLong heard=new AtomicLong(System.nanoTime());
        AtomicBoolean left=new AtomicBoolean();
        OutputStream guarded=new OutputStream() {
            @Override public void write(int value) throws IOException { write(new byte[]{(byte)value},0,1); }
            @Override public void write(byte[] bytes,int offset,int count) throws IOException {
                if (left.get()) throw new InterruptedIOException("Update cancelled.");
                target.write(bytes,offset,count);
                heard.set(System.nanoTime());
            }
        };
        CompletableFuture<Void> done=new CompletableFuture<>();
        start(() -> {
            try { source.copy(folder,file,guarded,limit,cancel,progress); done.complete(null); }
            catch (Throwable e) { done.completeExceptionally(e); }
        });
        cancel.abortWith(() -> done.completeExceptionally(new CancellationException()));
        try {
            while (true) {
                try { done.get(200,TimeUnit.MILLISECONDS); return; }
                catch (TimeoutException e) {
                    if (System.nanoTime()-heard.get()>3*patience.toNanos()) throw unanswered(source);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Update cancelled.");
        } catch (CancellationException e) {
            cancel.check();
            throw new InterruptedIOException("Update cancelled.");
        } catch (ExecutionException e) {
            cancel.check();
            throw failure(source,e.getCause());
        } finally { left.set(true); cancel.detach(); }
    }

    // ---------------------------------------------------------------- either place

    /** Brings the setup program to this computer and checks it there. Nothing is ever run from where it was published. */
    public Download download(Release release,Cancel cancel,LongConsumer progress) throws IOException {
        validate(release);
        Asset installer=release.installer;
        Source source=release.fromFolder() ? source(release.folder) : null;
        if (release.fromFolder() && source==null) throw new IOException("Invalid release origin. Nothing was copied.");
        fish.Log.info(Updates.class,(source==null ? "Downloading Fish "+release.version() : "Copying Fish "+release.version()+" from the update folder")
                +": "+installer.name+", "+installer.size+" bytes");
        Path directory=stagingRoot==null ? Files.createTempDirectory("Fish-update-") : Files.createTempDirectory(stagingRoot,"Fish-update-");
        Download download=new Download(release,directory,directory.resolve(installer.name));
        boolean success=false;
        try {
            Path partial=download.installer.resolveSibling(installer.name+".part");
            if (source==null) downloaded(release,partial,cancel,progress);
            else copied(source,release,partial,cancel,progress);
            Files.move(partial,download.installer,StandardCopyOption.ATOMIC_MOVE);
            platform.inspectAndMark(download.installer);
            fish.Log.info(Updates.class,"Update "+installer.name+" matches its published SHA-256 and passed inspection");
            cancel.check(); success=true; return download;
        } finally { if (!success) download.close(); }
    }
    public void launch(Download download,long pid,Path dataDirectory) throws IOException {
        validate(download.release);
        if (!download.installer.toAbsolutePath().normalize().getParent().equals(download.directory.toAbsolutePath().normalize())
                || !download.installer.getFileName().toString().equals(download.release.installer.name)
                || Files.isSymbolicLink(download.directory))
            throw new IOException("Invalid update staging directory.");
        verify(download.installer,download.release.installer);
        fish.Log.info(Updates.class,"Starting setup for Fish "+download.release.version());
        platform.launch(download.installer,download.release.installer.hash,pid,dataDirectory);
    }
    private static void validate(Release release) throws IOException {
        try {
            Asset installer=release.installer;
            if (!installer.name.equals(installerName(release.version)) || !installer.hash.matches("[a-f0-9]{64}")
                    || installer.size<1 || installer.size>MAX_INSTALLER)
                throw new IllegalArgumentException();
            if (release.fromFolder()) {
                // A release found in a folder names files there by version only; it carries no address of any kind.
                if (release.tag!=null || release.url!=null || release.checksums!=null || installer.url!=null) throw new IllegalArgumentException();
                return;
            }
            if (!Version.parse(release.tag).equals(release.version)
                    || !release.url.equals(URI.create("https://github.com/tsafago/Fish/releases/tag/"+release.tag)))
                throw new IllegalArgumentException();
            for (Asset asset:List.of(installer,release.checksums)) {
                if (!asset.hash.matches("[a-f0-9]{64}") || asset.size<1 || asset.size>MAX_INSTALLER
                        || !asset.url.equals(URI.create("https://github.com/tsafago/Fish/releases/download/"+release.tag+"/"+asset.name)))
                    throw new IllegalArgumentException();
            }
            if (!release.checksums.name.equals("SHA256SUMS.txt") || release.checksums.size>32768) throw new IllegalArgumentException();
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new IOException("Invalid release origin, names or integrity metadata. Nothing was downloaded or copied.",e);
        }
    }
    private static void verify(Path file,Asset asset) throws IOException {
        if (Files.isSymbolicLink(file) || !Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)
                || Files.size(file)!=asset.size || !hash(file).equals(asset.hash))
            throw new IOException("Installer failed its published size/SHA-256 check. Nothing was run.");
    }
    public static String hash(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    private static String hash(Path file) throws IOException {
        try (InputStream input=Files.newInputStream(file)) {
            MessageDigest digest=MessageDigest.getInstance("SHA-256"); byte[] buffer=new byte[65536]; int size;
            while ((size=input.read(buffer))!=-1) digest.update(buffer,0,size);
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    @Override public void close() {
        readers.shutdownNow();
        try {
            if (transport!=null) transport.close();
            if (pinned!=null) pinned.close();
        } catch (Exception e) { fish.Log.detail(Updates.class,"Closing the update source: "+e.getMessage()); }
    }
}
