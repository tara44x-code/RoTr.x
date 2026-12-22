package com.rottr.android;
import java.io.*;
import java.nio.file.*;
/* backup-v1 host test: backup, damage, restore, bad zip leaves saves untouched. */
public class TestSaveBackup {
    static void ck(boolean b, String m) { if (!b) { System.out.println("FAIL " + m); System.exit(1); } }
    static void put(File f, String s) throws IOException { f.getParentFile().mkdirs(); Files.write(f.toPath(), s.getBytes("UTF-8")); }
    static String get(File f) throws IOException { return new String(Files.readAllBytes(f.toPath()), "UTF-8"); }
    public static void main(String[] a) throws Exception {
        File root = Files.createTempDirectory("rotrxbk").toFile();
        File saves = new File(root, "files/saves"), ct = new File(root, "files/ct/active.ct");
        put(new File(saves, "76561197960267366/save0.dat"), "LARA-PROGRESS-42");
        put(new File(saves, "76561197960267366/profile.dat"), "PROFILE");
        put(new File(saves, "steam_remote/settings.bin"), "SET");
        put(ct, "<CheatTable/>");
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        int n = SaveBackup.write(bo, saves, ct, "{\"fps_cap\":{\"t\":\"i\",\"v\":40}}", "test");
        ck(n == 4, "count " + n);
        byte[] zip = bo.toByteArray();
        // damage: lose progress, add junk, change CT
        put(new File(saves, "76561197960267366/save0.dat"), "OLD");
        put(new File(saves, "junk.dat"), "X");
        put(ct, "<other/>");
        SaveBackup.Restored r = SaveBackup.read(new ByteArrayInputStream(zip), saves, ct, new File(root, "files"));
        ck(r.saves == 3 && r.ct, "restored " + r.saves);
        ck(get(new File(saves, "76561197960267366/save0.dat")).equals("LARA-PROGRESS-42"), "save back");
        ck(!new File(saves, "junk.dat").exists(), "junk removed");
        ck(get(ct).equals("<CheatTable/>"), "ct back");
        ck(r.prefsJson.contains("fps_cap"), "prefs");
        ck(!new File(root, "files/restore_tmp").exists(), "tmp cleaned");
        // not a backup: nothing changes
        ByteArrayOutputStream other = new ByteArrayOutputStream();
        try (java.util.zip.ZipOutputStream z = new java.util.zip.ZipOutputStream(other)) {
            z.putNextEntry(new java.util.zip.ZipEntry("saves/76561197960267366/save0.dat")); z.write("EVIL".getBytes()); z.closeEntry();
        }
        boolean threw = false;
        try { SaveBackup.read(new ByteArrayInputStream(other.toByteArray()), saves, ct, new File(root, "files")); } catch (IOException e) { threw = true; }
        ck(threw && get(new File(saves, "76561197960267366/save0.dat")).equals("LARA-PROGRESS-42"), "foreign zip ignored");
        // path traversal
        ByteArrayOutputStream bad = new ByteArrayOutputStream();
        try (java.util.zip.ZipOutputStream z = new java.util.zip.ZipOutputStream(bad)) {
            z.putNextEntry(new java.util.zip.ZipEntry(SaveBackup.MARKER)); z.closeEntry();
            z.putNextEntry(new java.util.zip.ZipEntry("saves/../../evil.txt")); z.write("x".getBytes()); z.closeEntry();
        }
        threw = false;
        try { SaveBackup.read(new ByteArrayInputStream(bad.toByteArray()), saves, ct, new File(root, "files")); } catch (IOException e) { threw = true; }
        ck(threw && !new File(root, "evil.txt").exists() && get(new File(saves, "76561197960267366/save0.dat")).equals("LARA-PROGRESS-42"), "traversal blocked");
        SaveBackup.deleteTree(root);
        System.out.println("PASS backup-v1");
    }
}
