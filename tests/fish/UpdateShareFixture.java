package fish.update;

import fish.Main;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongConsumer;

/** Update folders for fixtures, in scratch directories. Nothing here goes near a real one. */
public final class UpdateShareFixture {
    private UpdateShareFixture() {}
    public static final byte[] EXE="MZ synthetic installer bytes - never executed".getBytes(StandardCharsets.UTF_8);

    public static String futureVersion() {
        Updates.Version current=Updates.Version.parse(Main.VERSION);
        return current.major()+"."+current.minor()+"."+Math.incrementExact(current.patch());
    }
    /** release.json as scripts\new-update-drop.ps1 writes it. */
    public static String manifest(String version,boolean beta,long size,String hash) {
        return "{\r\n    \"format\":  1,\r\n    \"product\":  \"Fish\",\r\n    \"version\":  \""+version+"\",\r\n    \"channel\":  \""
                +(beta ? "beta" : "stable")+"\",\r\n    \"installer\":  \"Fish-"+version+"-setup.exe\",\r\n    \"size\":  "+size
                +",\r\n    \"sha256\":  \""+hash+"\",\r\n    \"signature\":  \"NotSigned\",\r\n    \"signer\":  \"\"\r\n}\r\n";
    }
    public static Path publish(Path share,String version,boolean beta) throws IOException {
        return publish(share,version,beta,EXE,null);
    }
    /** In the order a release is published: the setup, the notes, and release.json last. */
    public static Path publish(Path share,String version,boolean beta,byte[] installer,String notes) throws IOException {
        Path folder=Files.createDirectories(share.resolve(version));
        Files.write(folder.resolve("Fish-"+version+"-setup.exe"),installer);
        if (notes!=null) Files.writeString(folder.resolve(Updates.NOTES),notes);
        Files.writeString(folder.resolve(Updates.MANIFEST),manifest(version,beta,installer.length,Updates.hash(installer)));
        return folder;
    }

    /** A share with nothing in it: every check answers "up to date". */
    public static Updates.Source empty() {
        return new Updates.Source() {
            @Override public List<String> folders() { return List.of(); }
            @Override public long size(String folder,String file) { return -1; }
            @Override public void copy(String folder,String file,OutputStream target,long limit,Updates.Cancel cancel,LongConsumer progress) throws IOException {
                throw new IOException("Nothing is published in this fixture.");
            }
        };
    }
    /** For fixtures in which looking for an update at all is a failure. */
    public static Updates.Source forbidden(String message) {
        return new Updates.Source() {
            @Override public List<String> folders() { throw new AssertionError(message); }
            @Override public long size(String folder,String file) { throw new AssertionError(message); }
            @Override public void copy(String folder,String file,OutputStream target,long limit,Updates.Cancel cancel,LongConsumer progress) {
                throw new AssertionError(message);
            }
        };
    }

    /** A folder read exactly as the real share is, with the faults a fixture can switch on. */
    public static final class Share implements Updates.Source {
        private final Updates.Source real;
        public final AtomicInteger checks=new AtomicInteger(),copies=new AtomicInteger(),reads=new AtomicInteger();
        /** The folder cannot be reached. */
        public volatile boolean fail;
        /** A setup copy waits until this is cleared or the copy is cancelled. */
        public volatile boolean block;
        public Share(Path folder) { real=Updates.at(folder); }
        @Override public String place() { return real.place(); }
        @Override public List<String> folders() throws IOException {
            checks.incrementAndGet(); reads.incrementAndGet();
            if (fail) throw new IOException("Synthetic network refusal; no real connection was attempted");
            return real.folders();
        }
        @Override public long size(String folder,String file) throws IOException {
            reads.incrementAndGet();
            if (fail) throw new IOException("Synthetic network refusal; no real connection was attempted");
            return real.size(folder,file);
        }
        @Override public void copy(String folder,String file,OutputStream target,long limit,Updates.Cancel cancel,LongConsumer progress) throws IOException {
            reads.incrementAndGet();
            if (fail) throw new IOException("Synthetic network refusal; no real connection was attempted");
            if (file.endsWith(".exe")) {
                copies.incrementAndGet();
                for (int count=0;block && count<1000;count++) {
                    cancel.check();
                    try { Thread.sleep(10); } catch (InterruptedException e) { Thread.currentThread().interrupt(); cancel.check(); }
                }
            }
            real.copy(folder,file,target,limit,cancel,progress);
        }
    }
}
