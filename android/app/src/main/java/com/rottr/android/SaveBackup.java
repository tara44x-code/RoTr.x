package com.rottr.android;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** backup-v1: progress + settings in one ZIP (owner request 2026-12-22).
 *  saves/...      the game's saves (Launcher.saveDir, app-private storage)
 *  ct/active.ct   the imported CT table
 *  prefs.json     launcher settings (written/read by Launcher)
 *  rotrx_backup.txt  marker + version
 *  Plain java.io/java.util.zip only, so tests/TestSaveBackup.java runs on a PC. */
final class SaveBackup {
    static final String MARKER = "rotrx_backup.txt";

    static int write(OutputStream os, File saves, File ct, String prefsJson, String version) throws IOException {
        int n = 0;
        ZipOutputStream z = new ZipOutputStream(os);
        z.putNextEntry(new ZipEntry(MARKER));
        z.write(("RoTr.x backup-v1\nversion=" + version + "\n").getBytes(StandardCharsets.UTF_8));
        z.closeEntry();
        if (saves != null && saves.isDirectory()) n += addDir(z, saves, "saves/");
        if (ct != null && ct.isFile()) { addFile(z, ct, "ct/active.ct"); n++; }
        if (prefsJson != null) {
            z.putNextEntry(new ZipEntry("prefs.json"));
            z.write(prefsJson.getBytes(StandardCharsets.UTF_8));
            z.closeEntry();
        }
        z.finish();
        z.flush();
        return n;
    }

    private static int addDir(ZipOutputStream z, File dir, String prefix) throws IOException {
        int n = 0;
        File[] l = dir.listFiles();
        if (l == null) return 0;
        java.util.Arrays.sort(l);
        for (File f : l) {
            if (f.isDirectory()) n += addDir(z, f, prefix + f.getName() + "/");
            else if (f.isFile()) { addFile(z, f, prefix + f.getName()); n++; }
        }
        return n;
    }
    private static void addFile(ZipOutputStream z, File f, String name) throws IOException {
        ZipEntry e = new ZipEntry(name);
        e.setTime(f.lastModified());
        z.putNextEntry(e);
        try (InputStream in = new FileInputStream(f)) { copy(in, z); }
        z.closeEntry();
    }
    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] b = new byte[65536]; int k;
        while ((k = in.read(b)) > 0) out.write(b, 0, k);
    }

    static final class Restored { int saves; boolean ct; String prefsJson; }

    /** Unpacks into a temp folder first; only a complete, valid backup
     *  replaces the current saves (so a broken file changes nothing). */
    static Restored read(InputStream is, File saves, File ct, File tmpRoot) throws IOException {
        File tmp = new File(tmpRoot, "restore_tmp");
        deleteTree(tmp);
        tmp.mkdirs();
        Restored r = new Restored();
        boolean marker = false;
        try (ZipInputStream z = new ZipInputStream(is)) {
            ZipEntry e;
            while ((e = z.getNextEntry()) != null) {
                String name = e.getName().replace('\\', '/');
                if (e.isDirectory()) continue;
                if (name.startsWith("/") || name.contains("../") || name.equals("..")) throw new IOException("bad entry " + name);
                if (name.equals(MARKER)) { marker = true; continue; }
                if (name.equals("prefs.json")) {
                    ByteArrayOutputStream bo = new ByteArrayOutputStream();
                    copy(z, bo);
                    r.prefsJson = new String(bo.toByteArray(), StandardCharsets.UTF_8);
                    continue;
                }
                if (!name.startsWith("saves/") && !name.equals("ct/active.ct")) continue;
                File out = new File(tmp, name);
                if (!out.getCanonicalPath().startsWith(tmp.getCanonicalPath() + File.separator)) throw new IOException("bad entry " + name);
                out.getParentFile().mkdirs();
                try (OutputStream o = new FileOutputStream(out)) { copy(z, o); }
                if (e.getTime() > 0) out.setLastModified(e.getTime());
                if (name.startsWith("saves/")) r.saves++; else r.ct = true;
            }
        }
        if (!marker) { deleteTree(tmp); throw new IOException("مو ملف نسخة احتياطية مال RoTr.x"); }
        File newSaves = new File(tmp, "saves");
        if (r.saves > 0 && newSaves.isDirectory()) {
            deleteTree(saves);
            saves.getParentFile().mkdirs();
            if (!newSaves.renameTo(saves)) { saves.mkdirs(); copyTree(newSaves, saves); }
        }
        File newCt = new File(tmp, "ct/active.ct");
        if (r.ct && newCt.isFile()) {
            ct.getParentFile().mkdirs();
            ct.delete();
            if (!newCt.renameTo(ct)) try (InputStream in = new FileInputStream(newCt); OutputStream o = new FileOutputStream(ct)) { copy(in, o); }
        }
        deleteTree(tmp);
        return r;
    }

    static void copyTree(File src, File dst) throws IOException {
        File[] l = src.listFiles();
        if (l == null) return;
        dst.mkdirs();
        for (File f : l) {
            File d = new File(dst, f.getName());
            if (f.isDirectory()) copyTree(f, d);
            else try (InputStream in = new FileInputStream(f); OutputStream o = new FileOutputStream(d)) { copy(in, o); }
        }
    }
    static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] l = f.listFiles();
        if (l != null) for (File c : l) deleteTree(c);
        f.delete();
    }
}
