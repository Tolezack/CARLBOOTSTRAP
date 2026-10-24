#!/usr/bin/env python3
"""Regression test compiling actual modified tar boundary guard with javac."""
from pathlib import Path
import subprocess
import tempfile
import patch_instances

src = Path(patch_instances.__file__).read_text()
start = src.index('                File root = targetDir.getCanonicalFile();')
end = src.index('                if (atRoot) {', start)
guard = src[start:end]
guard = guard.replace('entry.getName()', 'entryName').replace('entry.isDirectory()', 'isDirectory')
java = '''import java.io.*;
public class TarGuardTest {
    static boolean allowed(File targetDir, String entryName, boolean isDirectory) throws Exception {
        try {
''' + guard + '''            return true;
        } catch (IOException ex) { return false; }
    }
    public static void main(String[] args) throws Exception {
        File dir = new File(args[0], "install");
        dir.mkdirs();
        if (!allowed(dir, ".", true) || !allowed(dir, "./", true))
            throw new Exception("Valid tar root directory was rejected");
        if (allowed(dir, ".", false))
            throw new Exception("Invalid file at tar root was accepted");
        String[] good = {"vintagestory/", "./vintagestory/assets/", "Lib/libGL.so"};
        for (String s : good)
            if (!allowed(dir, s, true)) throw new Exception("Rejected valid entry: " + s);
        String[] evil = {"../outside", "../../outside", "vintagestory/../../../escape"};
        for (String s : evil)
            if (allowed(dir, s, false)) throw new Exception("Allowed escape: " + s);
        File external = new File(args[0], "outside"); external.mkdirs();
        java.nio.file.Files.createSymbolicLink(new File(dir, "linked").toPath(), external.toPath());
        if (allowed(dir, "linked/attack", false)) throw new Exception("Allowed symlink escape");
        System.out.println("TAR GUARD OK: root, nested paths, traversal, symlink escape");
    }
}'''
with tempfile.TemporaryDirectory() as d:
    wd = Path(d)
    (wd/'TarGuardTest.java').write_text(java)
    subprocess.run(['javac', 'TarGuardTest.java'], cwd=wd, check=True)
    subprocess.run(['java','TarGuardTest',str(wd)], cwd=wd,check=True)
