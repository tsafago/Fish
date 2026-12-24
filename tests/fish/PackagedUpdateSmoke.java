package fish.update;

import fish.Main;
import fish.LaunchBroker;
import java.nio.file.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Actual private JVM: what updating needs is in the runtime, and isolated loopback launch IPC. No auth or GUI, and
 * no network unless run with --online, which reads Fish's public release list once and downloads nothing.
 */
public final class PackagedUpdateSmoke {
    public static void main(String[] args) throws Exception {
        String version=(String)Main.class.getField("VERSION").get(null);
        Updates.Version.parse(version);
        if (ModuleLayer.boot().findModule("java.net.http").isEmpty() || ModuleLayer.boot().findModule("jdk.crypto.ec").isEmpty())
            throw new AssertionError("Private runtime is missing HTTPS update modules.");
        if (!"api.github.com".equals(Updates.API.getHost()) || !"https".equals(Updates.API.getScheme()))
            throw new AssertionError("Unexpected update source: "+Updates.API);
        boolean online=java.util.Arrays.asList(args).contains("--online");
        if (online) {
            Updates.Version current=Updates.Version.parse(version);
            // Not a fixture run: the service that ships, over HTTPS, against the public feed.
            try (Updates service=new Updates()) {
                var offered=service.check("0.7.2",fish.model.UpdateSettings.Channel.PREVIEW_PATCHES,new Updates.Cancel());
                if (offered.isEmpty() || offered.get().version().compareTo(Updates.Version.parse("0.7.2"))<=0 || offered.get().fromFolder())
                    throw new AssertionError("A newer public preview is not selected from a 0.7.2 client: "+offered);
                var next=service.check(version,fish.model.UpdateSettings.Channel.PREVIEW_PATCHES,new Updates.Cancel());
                if (next.isPresent() && next.get().version().compareTo(current)<=0)
                    throw new AssertionError("Published version would reinstall or downgrade this client.");
                System.out.println("ONLINE: from 0.7.2 the public feed offers Fish "+offered.get().version()+"; from "+version+" it offers "
                        +next.map(release -> "Fish "+release.version()).orElse("nothing newer")+". Nothing was downloaded.");
            }
        }
        Path root=Files.createTempDirectory("Fish-packaged-ipc-");
        AtomicInteger windows=new AtomicInteger();
        var owner=LaunchBroker.claim(root,"packaged-"+version,() -> { windows.incrementAndGet(); return true; });
        try {
            if (!LaunchBroker.claim(root,"packaged-"+version,() -> false).forwarded() || windows.get()!=1)
                throw new AssertionError("Packaged private runtime cannot forward restricted new-window IPC.");
        } finally {
            owner.broker().close(); owner.store().close();
            Files.deleteIfExists(root.resolve("workspace.lock")); Files.delete(root);
        }
        System.out.println("PASS packaged Fish "+version+" private JVM: HTTPS update modules, GitHub as the update source, private launch IPC; "+(online ? "one read of the public release list, no download" : "no network")+", no auth or GUI.");
    }
}
