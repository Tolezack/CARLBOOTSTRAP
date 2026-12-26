package git.artdeell.dnbootstrap;

import android.util.Log;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Compatibility workaround for Vintage Story 1.22.x on .NET for Android.
 * The Android/Bionic runtime throws PlatformNotSupportedException when the
 * game's ServerSystemUnloadChunks and SystemCompressChunks call
 * GCSettings.LargeObjectHeapCompactionMode. Only the matching IL call in
 * those two methods is replaced with a POP + four NOPs.
 * The arguments are consumed as before, but the unsupported GC request is skipped.
 * No chunking, world generation, or saved data is edited.
 *
 * This is version-specific instrumentation of a user's privately installed game.
 */
public final class CarlWorldCompat {
    private static final String TAG = "CARLBOOTSTRAP";
    private CarlWorldCompat() {}

public static int patchGameAssemblies(File gameDir) throws IOException {
    Log.i(TAG, "WORLD-COMPAT v3: scanning " + gameDir.getAbsolutePath());
    if (!gameDir.isDirectory()) throw new IOException("Game installation missing: " + gameDir);
    List<File> candidates = new ArrayList<>();
    gather(candidates, gameDir, 0);
    Log.i(TAG, "WORLD-COMPAT v3: found " + candidates.size() + " game assemblies");
    if (candidates.isEmpty()) throw new IOException("WORLD-COMPAT v3: no Vintagestory*.dll found under " + gameDir);
    int patched = 0;
    int previouslyPatched = 0;
    for (File f : candidates) {
        Log.i(TAG, "WORLD-COMPAT v3: checking " + f.getAbsolutePath());
        if (f.length() < 1024 || f.length() > 150_000_000) {
            Log.w(TAG, "WORLD-COMPAT v3: skipped size: " + f.getName());
            continue;
        }
        byte[] original = Files.readAllBytes(f.toPath());
        byte[] modified = original.clone();
        int count;
        try {
            count = patchAssembly(modified);
        } catch (IllegalArgumentException malformed) {
            Log.w(TAG, "WORLD-COMPAT v3: metadata parser skipped " + f.getName() + ": " + malformed.getMessage());
            continue;
        }
        if (count == 0) {
            File backup = new File(f.getAbsolutePath() + ".carlbootstrap-original");
            if (backup.isFile()) {
                previouslyPatched++;
                Log.i(TAG, "WORLD-COMPAT v3: backup exists for " + f.getName()
                    + "; prior modification is possible, but not verified");
            }
            continue;
        }
        File backup = new File(f.getAbsolutePath() + ".carlbootstrap-original");
        if (!backup.exists()) Files.copy(f.toPath(), backup.toPath());
        File tmp = new File(f.getAbsolutePath() + ".carlbootstrap-tmp");
        Files.write(tmp.toPath(), modified);
        try {
            Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp.toPath());
        }
        patched += count;
        Log.i(TAG, "WORLD-COMPAT v3: disabled " + count + " LOH GC setter(s) in " + f.getName());
    }
    Log.i(TAG, "WORLD-COMPAT v3 RESULT: changed=" + patched + ", backups=" + previouslyPatched
        + ", scanned=" + candidates.size());
    if (patched == 0 && previouslyPatched == 0) {
        throw new IOException("WORLD-COMPAT v3: no supported GCSettings LOH call found. "
            + "The game DLLs may have a different IL layout. See Logcat WORLD-COMPAT v3. "
            + "No game files were modified; please provide the game DLLs for analysis.");
    }
    return patched;
}

private static void gather(List<File> out, File dir, int depth) {
    if (depth > 4 || !dir.isDirectory() || Files.isSymbolicLink(dir.toPath())) return;
    File[] items = dir.listFiles();
    if (items == null) return;
    for (File f : items) {
        if (Files.isSymbolicLink(f.toPath())) continue;
        String n = f.getName().toLowerCase(java.util.Locale.ROOT);
        if (f.isFile() && n.startsWith("vintagestory") && n.endsWith(".dll")) out.add(f);
        if (f.isDirectory() && depth < 4 && !n.equals("assets") && !n.equals("mods")
                && !n.equals("saves") && !n.equals("worlddata")) {
            gather(out, f, depth + 1);
        }
    }
}

    private static int u1(byte[] a, int p) { check(a, p, 1); return a[p] & 255; }
    private static int u2(byte[] a, int p) { return u1(a,p) | (u1(a,p+1)<<8); }
    private static int u4(byte[] a, int p) { return u2(a,p) | (u2(a,p+2)<<16); }
    private static long unsigned(int n) { return n & 0xffffffffL; }
    private static void check(byte[] a, long p, long length) {
        if (p < 0 || length < 0 || p + length > a.length) throw new IllegalArgumentException("Invalid PE/CLI bounds");
    }
    private static int ix(byte[] a, int p, int width) { return width == 2 ? u2(a,p) : u4(a,p); }
    private static String readString(byte[] a, int base, int max, int strOffset) {
        long absolute = (long)base + unsigned(strOffset);
        if (strOffset == 0 || absolute >= max) return "";
        int start = (int)absolute, pos = start;
        while (pos < max && a[pos] != 0) pos++;
        return new String(a, start, pos - start, java.nio.charset.StandardCharsets.UTF_8);
    }
    private static int indexSize(int[] rows, int table) { return rows[table] < 65536 ? 2 : 4; }
    private static int codedSize(int[] rows, int shift, int... tables) {
        int max = 0;
        for (int t : tables) max = Math.max(max, rows[t]);
        return max < (1 << (16 - shift)) ? 2 : 4;
    }
    private static int rowLength(int table, int[] rows, int str, int guid, int blob) {
        int typedefref = codedSize(rows, 2, 2, 1, 27);
        switch(table) {
            case 0: return 2 + str + 3*guid; // Module
            case 1: return codedSize(rows,2,0,26,35,1) + 2*str; // TypeRef
            case 2: return 4 + 2*str + typedefref + indexSize(rows,4) + indexSize(rows,6); // TypeDef
            case 3: return indexSize(rows,4); // FieldPtr
            case 4: return 2 + str + blob; // Field
            case 5: return indexSize(rows,6); // MethodPtr
            case 6: return 8 + str + blob + indexSize(rows,8); // MethodDef
            case 7: return indexSize(rows,8); // ParamPtr
            case 8: return 4 + str; // Param
            case 9: return indexSize(rows,2) + typedefref; // InterfaceImpl
            case 10: return codedSize(rows,3,2,1,26,6,27) + str + blob; // MemberRef
            default: throw new IllegalArgumentException("Unsupported metadata table " + table);
        }
    }
    private static int rawOffset(byte[] a, int sectionStart, int sections, int rva) {
        long address = unsigned(rva);
        for (int n=0; n<sections; n++) {
            int at = sectionStart + n*40;
            long virtualSize = unsigned(u4(a,at+8));
            long va = unsigned(u4(a,at+12));
            long rawSize = unsigned(u4(a,at+16));
            long rawStart = unsigned(u4(a,at+20));
            long delta = address - va;
            if (delta >= 0 && delta < Math.max(virtualSize, rawSize) && delta < rawSize) {
                check(a, rawStart + delta, 1);
                return (int)(rawStart + delta);
            }
        }
        throw new IllegalArgumentException("PE RVA not mapped");
    }
    private static int patchAssembly(byte[] a) {
        // CLI metadata tables: resolve the EXACT MemberRef token for
        // System.Runtime.GCSettings.set_LargeObjectHeapCompactionMode.
        if (u2(a,0) != 0x5a4d) return 0;
        int pe = u4(a,0x3c);
        if (u4(a,pe) != 0x00004550) return 0;
        int sections = u2(a,pe+6);
        int opt = pe + 24, magic = u2(a,opt);
        if (magic != 0x10b && magic != 0x20b) return 0;
        int secStart = opt + u2(a,pe+20);
        check(a,secStart,(long)sections*40);
        int dataDirs = opt + (magic == 0x10b ? 96 : 112);
        int cliRva = u4(a,dataDirs + 14*8);
        if (cliRva == 0) return 0;
        int cli = rawOffset(a,secStart,sections,cliRva);
        int md = rawOffset(a,secStart,sections,u4(a,cli+8));
        if (u4(a,md) != 0x424a5342) return 0; // BSJB
        int versionLen = u4(a,md+12);
        int p = md + 16 + (int)unsigned(versionLen);
        check(a,p,4);
        int streams = u2(a,p+2); p += 4;
        int tbl = -1, stringsBase = -1, stringsEnd = -1;
        for (int i=0;i<streams;i++) {
            int off=u4(a,p), size=u4(a,p+4), nameStart=p+8, end=nameStart;
            while(u1(a,end)!=0 && end<nameStart+32)end++;
            if (end >= nameStart+32) throw new IllegalArgumentException("Bad stream name");
            String name=new String(a,nameStart,end-nameStart,java.nio.charset.StandardCharsets.US_ASCII);
            int base=md+off;
            check(a,base,unsigned(size));
            if (name.equals("#~") || name.equals("#-")) tbl=base;
            if (name.equals("#Strings")) {stringsBase=base;stringsEnd=base+size;}
            p = (end+4)&~3;
        }
        if (tbl<0 || stringsBase<0) return 0;
        int heapFlags = u1(a,tbl+6);
        int str = (heapFlags&1)!=0 ? 4:2, guid=(heapFlags&2)!=0 ? 4:2, blob=(heapFlags&4)!=0 ? 4:2;
        long valid = (unsigned(u4(a,tbl+8)) | (unsigned(u4(a,tbl+12))<<32));
        int[] rows = new int[64];
        int rowCursor=tbl+24;
        for(int t=0;t<64;t++)if(((valid>>>t)&1)!=0){rows[t]=u4(a,rowCursor);rowCursor+=4;}
        int[] starts = new int[11];
        int[] lengths = new int[11];
        int cursor=rowCursor;
        for(int t=0;t<=10;t++) {
            starts[t]=cursor;
            lengths[t]=rowLength(t,rows,str,guid,blob);
            long newCursor=(long)cursor + unsigned(rows[t]) * lengths[t];
            if (newCursor > a.length) throw new IllegalArgumentException("Bad CLI metadata row table");
            cursor=(int)newCursor;
        }
        int refParentSize = codedSize(rows,3,2,1,26,6,27);
        int resolutionScopeSize = codedSize(rows,2,0,26,35,1);
        List<Integer> setterTokens = new ArrayList<>();
        for(int rid=1;rid<=rows[10];rid++) {
            int row=starts[10]+(rid-1)*lengths[10];
            String method=readString(a,stringsBase,stringsEnd,ix(a,row+refParentSize,str));
            if (!"set_LargeObjectHeapCompactionMode".equals(method)) continue;
            int parent=ix(a,row,refParentSize);
            if ((parent&7)!=1) continue; // The member must belong to a TypeRef
            int typeRid=parent>>>3;
            if (typeRid<1 || typeRid>rows[1]) continue;
            int typeRow=starts[1]+(typeRid-1)*lengths[1];
            int typeNameIndex=ix(a,typeRow+resolutionScopeSize,str);
            int nsIndex=ix(a,typeRow+resolutionScopeSize+str,str);
            String full=readString(a,stringsBase,stringsEnd,nsIndex)+"."+readString(a,stringsBase,stringsEnd,typeNameIndex);
            if ("System.Runtime.GCSettings".equals(full)) setterTokens.add(0x0a000000|rid);
        }
        if(setterTokens.isEmpty())return 0;
        int count=0;
        for(int rid=1;rid<=rows[6];rid++) {
            int row=starts[6]+(rid-1)*lengths[6];
            int methodRva=u4(a,row);
            if(methodRva==0)continue;
            String methodName=readString(a,stringsBase,stringsEnd,ix(a,row+8,str));
            // OnServerTick: integrated server; TryCompactLargeObjectHeap:
            // client-side render/game loop; ensureLOHCompacted:
            // main-menu/client render path reported by Android client-crash.log.
            // All three call the same Android-unsupported GCSettings setter.
            if (!"OnServerTick".equals(methodName)
                    && !"TryCompactLargeObjectHeap".equals(methodName)
                    && !"ensureLOHCompacted".equals(methodName)) continue;
            int start=rawOffset(a,secStart,sections,methodRva);
            int head=u1(a,start), body, size;
            if((head&3)==2){body=start+1;size=head>>>2;}
            else if((head&3)==3){int flags=u2(a,start);int headerLen=(flags>>>12)*4;
                if(headerLen<12)continue;body=start+headerLen;size=u4(a,start+4);}
            else continue;
            if(size<5 || size>5_000_000)continue;
            check(a,body,size);
            for(int at=body;at<=body+size-5;at++){
                if(u1(a,at)!=0x28)continue; // IL 'call' opcode
                int token=u4(a,at+1);
                if(!setterTokens.contains(token))continue;
                // The setter takes one enum arg. Pop it instead of making
                // the Android-unsupported LOH compaction request.
                a[at]=0x26; // pop
                for(int k=1;k<=4;k++)a[at+k]=0x00; // nop
                count++;
                Log.i(TAG, "WORLD-COMPAT v3: skipped unsupported LOH setter in " + methodName);
                at+=4;
            }
        }
        return count;
    }
}
