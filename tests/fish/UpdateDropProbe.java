package fish.update;

import fish.model.UpdateSettings;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * A rehearsal against a folder made by the real build and publishing scripts (scripts\test-update-share.ps1):
 * the real share reader, the real Windows inspection of the real setup, and the launch boundary.
 * It never runs setup and never reads the real share.
 */
public final class UpdateDropProbe {
    private static void require(boolean passed,String message) { if (!passed) throw new AssertionError(message); }
    private static boolean empty(Path folder) throws IOException {
        try (var files=Files.list(folder)) { return files.findAny().isEmpty(); }
    }
    public static void main(String[] args) throws Exception {
        Path share=Path.of(args[0]),scratch=Path.of(args[2]);
        String version=args[1],mode=args[3];
        Path staging=Files.createDirectories(scratch.resolve("staging"));
        var all=UpdateSettings.Channel.PREVIEW_PATCHES;
        try (Updates service=new Updates(Updates.at(share),new UpdateSupport(),staging)) {
            switch (mode) {
                case "published" -> {
                    Updates.Release release=service.check("0.10.11",all,new Updates.Cancel()).orElseThrow();
                    require(release.version().toString().equals(version) && release.preview() && release.notes().contains("Fish "+version),
                            "The published release is offered with its channel and notes: "+release.version()+" beta="+release.preview());
                    require(service.check("0.10.11",UpdateSettings.Channel.STABLE,new Updates.Cancel()).isEmpty(),"A beta is not offered on the stable channel");
                    require(service.check(version,all,new Updates.Cancel()).isEmpty(),"The installed version is never offered again");
                    Path onShare=share.resolve(version).resolve(release.installer().name());
                    long[] seen={0};
                    try (Updates.Download download=service.download(release,new Updates.Cancel(),count -> seen[0]=count)) {
                        require(download.installer().startsWith(staging) && !download.installer().startsWith(share)
                                && Files.size(download.installer())==release.installer().size() && seen[0]==release.installer().size(),
                                "The setup was copied to local staging in full");
                        // download() has already put the copy through the real Windows inspection (64-bit program, Authenticode).
                        try {
                            service.launch(download,ProcessHandle.current().pid(),scratch);
                            throw new AssertionError("The launcher accepted a process that is not Fish.exe");
                        } catch (IOException refused) {
                            require(refused.getMessage().contains("packaged Fish.exe"),"The handoff stopped for another reason: "+refused.getMessage());
                        }
                    }
                    require(empty(staging) && Files.size(onShare)==release.installer().size(),"Nothing is left staged, and the update folder was only read");
                    System.out.println("PASS Fish "+version+" from a published drop: offered with notes on the beta channel only, copied to local staging ("
                            +release.installer().size()+" bytes, SHA-256 "+release.installer().hash()+"), passed Windows inspection, and the launcher refused to run it from a process that is not Fish.exe.");
                }
                case "unfinished" -> {
                    try { service.check("0.10.11",all,new Updates.Cancel()); throw new AssertionError("An unfinished release was accepted or called up to date"); }
                    catch (Updates.Problem problem) {
                        require(problem.kind()==Updates.Problem.Kind.INCOMPLETE,"An unfinished release is reported as "+problem.kind()+": "+problem.getMessage());
                        System.out.println("PASS unfinished: "+problem.getMessage());
                    }
                }
                case "altered" -> {
                    Updates.Release release=service.check("0.10.11",all,new Updates.Cancel()).orElseThrow();
                    try { service.download(release,new Updates.Cancel(),count -> {}).close(); throw new AssertionError("An altered setup was accepted"); }
                    catch (Updates.Problem problem) {
                        require(problem.kind()==Updates.Problem.Kind.INVALID && empty(staging),"An altered setup is reported as "+problem.kind()+": "+problem.getMessage());
                        System.out.println("PASS altered: "+problem.getMessage());
                    }
                }
                default -> throw new IllegalArgumentException(mode);
            }
        }
    }
}
