#!/usr/bin/env python3
"""Make Vintage Story installs truly independent, and keep common runtime shared."""
from pathlib import Path
import argparse, shutil

def once(path, old, new):
    text=path.read_text('utf-8')
    if text.count(old)!=1: raise RuntimeError(f'{path}: expected once {old!r}, found {text.count(old)}')
    path.write_text(text.replace(old,new,1),'utf-8')

def patch(root):
    src=root/'app/src/main/java/git/artdeell/dnbootstrap'
    shutil.copy2(Path(__file__).with_name('CarlInstances.java'),src/'CarlInstances.java')
    appdirs=src/'assets/AppDirs.java'
    once(appdirs, 'import git.artdeell.dnbootstrap.io.IOUtil;', 'import git.artdeell.dnbootstrap.io.IOUtil;\nimport git.artdeell.dnbootstrap.CarlInstances;')
    once(appdirs, 'vs = new File(baseDir, "vs");', 'vs = CarlInstances.vsRoot(baseDir);')
    extractor=src/'assets/AssetsExtractor.java'
    once(extractor, '        FileUtils.deleteDirectory(appDirs.runtime);\n        FileUtils.deleteDirectory(appDirs.fontconfig);',
         '        // Runtime and fonts are shared across instances. Never erase them on game import.')
    once(extractor, '        extractAppComponent(assetManager, "dotnet-runtime.tgz", appDirs.runtime);\n        extractAppComponent(assetManager, "fontconfig.tgz", appDirs.fontconfig);',
         '        if (!IOUtil.checkComponentInstalled(appDirs.runtime)) extractAppComponent(assetManager, "dotnet-runtime.tgz", appDirs.runtime);\n        if (!IOUtil.checkComponentInstalled(appDirs.fontconfig)) extractAppComponent(assetManager, "fontconfig.tgz", appDirs.fontconfig);')
    check=src/'AssetsCheckActivity.java'
    once(check, '        AppDirs appDirs = new AppDirs(getFilesDir());',
         '        try { CarlInstances.migrate(getFilesDir()); }\n        catch (IOException e) { throw new IllegalStateException(\"Migration failed: \" + e.getMessage(), e); }\n        AppDirs appDirs = new AppDirs(getFilesDir());')
    # AssetsCheckActivity already has java.io? check upstream imports; add.
    once(check, 'import android.content.Intent;', 'import android.content.Intent;\nimport java.io.IOException;')
    starter=src/'DotnetStarter.java'
    once(starter, 'File homeDir = new File(appDirs.base, "home");', 'File homeDir = CarlInstances.dataHome(appDirs.base);\n        if (!homeDir.isDirectory() && !homeDir.mkdirs()) throw new IOException("Cannot create instance HOME");')
    # Permit legitimate TAR root directory entries without weakening traversal protection.
    io=src/'io/IOUtil.java'
    once(io, '                File destination = new File(targetDir, entry.getName());',
         '''                // Reject TAR links, devices and FIFOs until handled explicitly.
                if (!(entry.isFile() || entry.isDirectory()))
                    throw new IOException("Unsupported tar link/device: " + entry.getName());
                File root = targetDir.getCanonicalFile();
                File destination = new File(targetDir, entry.getName()).getCanonicalFile();
                boolean atRoot = destination.equals(root);
                boolean insideRoot = destination.getPath().startsWith(root.getPath() + File.separator);
                // An archive entry "." or "./" names the extraction root itself.
                if (!insideRoot && !(atRoot && entry.isDirectory()))
                    throw new IOException("Unsafe tar entry: " + entry.getName());
                if (atRoot) {
                    tryMkdirs(root);
                    continue;
                }''')
    main=src/'MainActivity.java'
    once(main, 'new File(getFilesDir(), "home/.config/VintagestoryData/Mods")',
         'new File(CarlInstances.dataHome(this), ".config/VintagestoryData/Mods")')
    print('Independent instances enabled; archives restricted to their target directory')

if __name__=='__main__':
    p=argparse.ArgumentParser();p.add_argument('upstream',type=Path);a=p.parse_args();patch(a.upstream.resolve())
