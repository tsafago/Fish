package fish.update;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.function.LongConsumer;

/**
 * An update folder, read with ordinary Windows file access under the signed-in account. The folder itself may be
 * on a network and sit behind DFS; that is the network's business and is followed. Inside it only real folders
 * named like a version are opened, and in those only files that are not links: a link could lead anywhere, and the
 * folder a person chose is the only place trusted.
 */
final class UpdateShare implements Updates.Source {
    private static final int MAX_ENTRIES=10_000;
    private final Path root;
    UpdateShare(Path root) { this.root=root.toAbsolutePath().normalize(); }
    @Override public String place() { return root.toString(); }

    @Override public List<String> folders() throws IOException {
        List<String> names=new ArrayList<>();
        int seen=0;
        try (DirectoryStream<Path> entries=Files.newDirectoryStream(root)) {
            for (Path entry:entries) {
                if (++seen>MAX_ENTRIES) throw new IOException("the folder holds more than "+MAX_ENTRIES+" entries");
                String name=entry.getFileName().toString();
                if (!Updates.releaseFolder(name)) continue;
                BasicFileAttributes attributes;
                try { attributes=Files.readAttributes(entry,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS); }
                catch (NoSuchFileException gone) { continue; }
                // isOther is how a junction or any other reparse point shows up.
                if (attributes.isDirectory() && !attributes.isSymbolicLink() && !attributes.isOther()) names.add(name);
                else fish.Log.detail(UpdateShare.class,"Ignored "+name+" in the update folder: it is a link or a file, not a folder");
            }
        } catch (DirectoryIteratorException e) { throw e.getCause(); }
        return names;
    }
    private Path file(String folder,String name) throws IOException {
        if (!Updates.releaseFolder(folder) || !name.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,100}") || name.endsWith("."))
            throw new Updates.Refused("that is not the name of a release file");
        Path path=root.resolve(folder).resolve(name);
        if (!path.equals(path.normalize()) || !root.equals(path.getParent().getParent()))
            throw new Updates.Refused("that file is outside the update folder");
        return path;
    }
    /** A deduplicated file on a file server is a reparse point too and is fine; a symbolic link is not. */
    private static BasicFileAttributes plain(Path path) throws IOException {
        BasicFileAttributes attributes=Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        if (attributes.isSymbolicLink() || attributes.isDirectory())
            throw new Updates.Refused(path.getFileName()+" is a link or a folder, not a file");
        return attributes;
    }
    @Override public long size(String folder,String name) throws IOException {
        try { return plain(file(folder,name)).size(); }
        catch (NoSuchFileException absent) { return -1; }
    }
    @Override public void copy(String folder,String name,OutputStream target,long limit,Updates.Cancel cancel,LongConsumer progress) throws IOException {
        Path path=file(folder,name);
        if (plain(path).size()>limit) throw new Updates.Refused(name+" is larger than expected");
        byte[] buffer=new byte[262144];
        long total=0;
        try (InputStream input=Files.newInputStream(path)) {
            for (int count;(count=input.read(buffer))!=-1;) {
                cancel.check();
                if ((total+=count)>limit) throw new Updates.Refused(name+" is larger than expected");
                target.write(buffer,0,count);
                progress.accept(total);
            }
        }
    }
}
