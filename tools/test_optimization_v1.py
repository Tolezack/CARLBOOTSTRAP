#!/usr/bin/env python3
"""Offline patch fixture: verifies compatibility with prior custom-resolution patch."""
from pathlib import Path
from tempfile import TemporaryDirectory
from patch_optimization_v1 import patch
import patch_resolution_custom

with TemporaryDirectory() as temp:
    root=Path(temp)
    j=root/'app/src/main/java/git/artdeell/dnbootstrap'
    j.mkdir(parents=True)
    (j/'CarlSettingsActivity.java').write_bytes(Path(__file__).with_name('CarlSettingsActivity.java').read_bytes())
    (j/'MainActivity.java').write_text('''        if (carlRenderScale < 0.99f) {
            final float scale = Math.max(0.5f, Math.min(1.0f, carlRenderScale));
                    int bufW = Math.max(320, Math.round(viewW * scale));
                    int bufH = Math.max(180, Math.round(viewH * scale));''')
    (j/'DotnetStarter.java').write_text('''public class DotnetStarter {
        int carlExitCode = MainActivity.runDotnet(selectedRuntime.getAbsolutePath(),
                trueVsDir.getAbsolutePath());
}''')
    patch_resolution_custom.patch(root)
    patch(root)
    settings=(j/'CarlSettingsActivity.java').read_text()
    starter=(j/'DotnetStarter.java').read_text()
    opt=(j/'CarlOptimization.java').read_text()
    assert 'DOTNET_GCConserveMemory' in opt
    assert 'DOTNET_gcServer' in opt and 'SMART PERF v1' in opt
    assert 'DOTNET_GCHeapHardLimitPercent' not in opt
    assert 'Perfil: mínimo GPU 50%' in settings
    assert 'customResolution();' in settings
    assert 'names[5]="Personalizado' in settings
    assert 'CarlOptimization.apply(appDirs.base, perfMajor)' in starter
    assert 'perfMajor >= 10' in starter
    assert 'currentScale' in opt and 'startWatch' in opt
    try:
        patch(root)
        raise AssertionError('Patch must reject double application')
    except RuntimeError: pass
print('PERF v1 custom resolution integration: PASS')
