package com.example.voicemirror;

import android.content.Context;
import android.content.res.AssetManager;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

final class AssetCopier {
    private AssetCopier() {
    }

    static File syncDir(Context context, String assetPath, String localName) throws IOException {
        File outDir = new File(context.getFilesDir(), localName);
        File marker = new File(outDir, ".synced");
        if (marker.exists()) {
            return outDir;
        }
        if (outDir.exists()) {
            deleteRecursive(outDir);
        }
        copyAssetDir(context.getAssets(), assetPath, outDir);
        if (!marker.createNewFile() && !marker.exists()) {
            throw new IOException("cannot create sync marker");
        }
        return outDir;
    }

    private static void copyAssetDir(AssetManager assets, String assetPath, File outDir)
            throws IOException {
        String[] children = assets.list(assetPath);
        if (children == null) {
            throw new IOException("missing asset path: " + assetPath);
        }
        if (children.length == 0) {
            copyAssetFile(assets, assetPath, outDir);
            return;
        }
        if (!outDir.exists() && !outDir.mkdirs()) {
            throw new IOException("cannot create directory: " + outDir);
        }
        for (String child : children) {
            String childAssetPath = assetPath + "/" + child;
            String[] grandChildren = assets.list(childAssetPath);
            if (grandChildren != null && grandChildren.length > 0) {
                copyAssetDir(assets, childAssetPath, new File(outDir, child));
            } else {
                copyAssetFile(assets, childAssetPath, new File(outDir, child));
            }
        }
    }

    private static void copyAssetFile(AssetManager assets, String assetPath, File outFile)
            throws IOException {
        File parent = outFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("cannot create parent for " + outFile);
        }
        try (InputStream in = assets.open(assetPath);
             OutputStream out = new FileOutputStream(outFile)) {
            byte[] buffer = new byte[16 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            out.flush();
        }
    }

    private static void deleteRecursive(File file) {
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteRecursive(child);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }
}
