package android.content.res;

import java.io.*;

public class AssetManager {
    private final File file;
    public AssetManager(File file) { this.file=file; }
    public InputStream open(String name) throws IOException { return new FileInputStream(file); }
}
