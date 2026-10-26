package git.artdeell.dnbootstrap;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.hardware.input.InputManager;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;

/** Controller discovery and press-to-bind editor; game touchscreen overlay not touched. */
public final class CarlControllerSettingsActivity extends Activity implements InputManager.InputDeviceListener {
    private InputManager manager;
    private LinearLayout column;
    private InputDevice selected;
    private String pendingAction;
    private AlertDialog captureDialog;
    private String lastKey;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private int dp(int x) { return Math.round(x * getResources().getDisplayMetrics().density); }
    private void title(String value, int size) {
        TextView t = new TextView(this); t.setText(value); t.setTextSize(size);
        t.setTextColor(Color.WHITE); t.setPadding(dp(5),dp(12),dp(5),dp(11)); column.addView(t);
    }
    private void button(String name, Runnable action) {
        Button b = new Button(this); b.setAllCaps(false); b.setText(name);
        b.setOnClickListener(v -> action.run()); column.addView(b);
    }
    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        manager=(InputManager)getSystemService(Context.INPUT_SERVICE);
        ScrollView scroll=new ScrollView(this);
        column=new LinearLayout(this); column.setOrientation(LinearLayout.VERTICAL);
        column.setBackgroundColor(0xff161d26); column.setPadding(dp(16),dp(18),dp(16),dp(24));
        scroll.addView(column); setContentView(scroll);
    }
    @Override protected void onResume() {
        super.onResume(); if(manager!=null) manager.registerInputDeviceListener(this,handler); refresh();
    }
    @Override protected void onPause() {
        if(manager!=null) manager.unregisterInputDeviceListener(this);
        cancelCapture(); super.onPause();
    }
    @Override public void onInputDeviceAdded(int id) { refresh(); }
    @Override public void onInputDeviceRemoved(int id) { refresh(); }
    @Override public void onInputDeviceChanged(int id) { refresh(); }
    private void refresh() {
        if(column==null) return;
        ArrayList<InputDevice> devices=new ArrayList<>();
        for(int id: InputDevice.getDeviceIds()) {
            InputDevice d=InputDevice.getDevice(id);
            if (CarlGamepad.isController(d)) devices.add(d);
        }
        if(selected==null || !CarlGamepad.isController(InputDevice.getDevice(selected.getId()))) selected=devices.isEmpty()?null:devices.get(0);
        column.removeAllViews();
        title("CONTROLE FÍSICO",24);
        title("Conecte um controle Xbox, PlayStation ou genérico por Bluetooth/USB. Para PS2, use adaptador USB OTG compatível.",13);
        if(devices.isEmpty()) { title("Nenhum controle detectado. Conecte e volte a esta tela.",16); button("Atualizar",this::refresh); return; }
        String[] names=new String[devices.size()]; int checked=0;
        for(int i=0;i<devices.size();i++) {
            InputDevice d=devices.get(i); names[i]=d.getName()+" • VID "+d.getVendorId()+" PID "+d.getProductId();
            if(selected!=null && selected.getId()==d.getId())checked=i;
        }
        final int selectedIndex=checked;
        button("Controle: "+names[checked]+" (trocar)",()->new AlertDialog.Builder(this)
                .setTitle("Controles conectados").setSingleChoiceItems(names,selectedIndex,(dialog,which)->{
                    selected=devices.get(which); dialog.dismiss(); refresh();
                }).setNegativeButton("Cancelar",null).show());
        title("Toque num botão do esquema, escolha a função e aperte o botão físico do controle. Também é possível escolher a função diretamente abaixo.",14);
        title("ESQUEMA DO CONTROLE",18);
        visualRow(new String[]{"LT","LB","VIEW","MENU","RB","RT"});
        visualRow(new String[]{"D-PAD ↑","D-PAD ←","D-PAD ↓","D-PAD →"});
        visualRow(new String[]{"X / □","Y / △","A / ✕","B / ○"});
        visualRow(new String[]{"L3","R3"});
        title("FUNÇÕES (SELEÇÃO DIRETA)",18);
        for(int i=1;i<CarlGamepad.FUNCTIONS.length;i++) {
            final int n=i;
            button(CarlGamepad.FUNCTIONS[n]+"  •  Mapear",()->learn(CarlGamepad.CODES[n],CarlGamepad.FUNCTIONS[n]));
        }
        title("ANALÓGICOS",18);
        title("Esquerdo: movimento WASD. Direito: câmera/mouse. Zona morta automática de 20%. Estes dois eixos são reservados para movimento.",13);
        final int sens=getSharedPreferences("carl_gamepad",MODE_PRIVATE).getInt("sensitivity",100);
        button("Velocidade da câmera: "+sens+"%",()->{
            String[] values={"50%","75%","100%","125%","150%","200%"}; int[] n={50,75,100,125,150,200};
            new AlertDialog.Builder(this).setTitle("Sensibilidade do analógico direito")
                .setItems(values,(d,i)->{ getSharedPreferences("carl_gamepad",MODE_PRIVATE).edit().putInt("sensitivity",n[i]).apply();refresh(); })
                .show();
        });
        title("BOTÕES MAPEADOS",18);
        String[] known={"K96","K97","K99","K100","K102","K103","K104","K105","K106","K107","K108","K109","K19","K20","K21","K22","AX17+","AX18+","AX15-","AX15+","AX16-","AX16+"};
        for(String k:known) {
            String bind=CarlGamepad.binding(this,selected,k);
            String label="Nenhuma";
            for(int i=0;i<CarlGamepad.CODES.length;i++) if(CarlGamepad.CODES[i].equals(bind)){ label=CarlGamepad.FUNCTIONS[i];break; }
            final String physical=k;
            button(CarlGamepad.inputName(k)+" → "+label,()->new AlertDialog.Builder(this)
                    .setTitle("Configurar "+CarlGamepad.inputName(physical))
                    .setItems(CarlGamepad.FUNCTIONS,(dialog,i)->{
                        CarlGamepad.bind(this,selected,physical,CarlGamepad.CODES[i]); refresh();
                    }).show());
        }
        button("Restaurar mapeamentos deste controle",()->new AlertDialog.Builder(this)
                .setTitle("Restaurar controles?")
                .setMessage("Apenas as configurações do controle selecionado serão restauradas.")
                .setNegativeButton("Cancelar",null).setPositiveButton("Restaurar",(d,w)->{
                    CarlGamepad.prefs(this,selected).edit().clear().apply(); refresh();
                }).show());
    }
    private void visualRow(String[] labels) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        column.addView(row);
        for(String label:labels) {
            Button b=new Button(this); b.setText(label); b.setAllCaps(false);b.setTextSize(11);
            row.addView(b,new LinearLayout.LayoutParams(0,dp(62),1));
            b.setOnClickListener(view->new AlertDialog.Builder(this)
                .setTitle("Botão "+label+": escolher função")
                .setItems(CarlGamepad.FUNCTIONS,(dialog,i)->{
                    if(i>0) learn(CarlGamepad.CODES[i],CarlGamepad.FUNCTIONS[i]);
                }).setNegativeButton("Cancelar",null).show());
        }
    }

    private void learn(String action,String function) {
        if(selected==null)return;
        pendingAction=action; lastKey=null;
        captureDialog=new AlertDialog.Builder(this).setTitle("Mapear: "+function)
                .setMessage("Aperte AGORA um botão no controle selecionado. Aceita gatilhos e direcional.\nVoltar cancela.")
                .setNegativeButton("Cancelar",(d,w)->cancelCapture()).create();
        captureDialog.setOnDismissListener(d-> {pendingAction=null;captureDialog=null;});
        captureDialog.setOnKeyListener((dialog,keyCode,event)-> {
            InputDevice d=event.getDevice();
            if (event.getAction()==KeyEvent.ACTION_DOWN && event.getRepeatCount()==0
                    && CarlGamepad.isController(d)) {
                return assign("K"+keyCode,event.getDeviceId());
            }
            return false;
        });
        captureDialog.show();
        if(captureDialog != null && captureDialog.getWindow()!=null) {
            captureDialog.getWindow().getDecorView().setOnGenericMotionListener(
                (v,event)->captureMotion(event));
        }
    }
    private void cancelCapture() { pendingAction=null; if(captureDialog!=null){AlertDialog d=captureDialog;captureDialog=null;d.dismiss();} }
    private boolean assign(String input,int deviceId) {
        if(pendingAction==null || selected==null || selected.getId()!=deviceId)return false;
        CarlGamepad.bind(this,selected,input,pendingAction);
        cancelCapture(); refresh(); return true;
    }
    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        InputDevice d=event.getDevice();
        if(pendingAction!=null && event.getAction()==KeyEvent.ACTION_DOWN && event.getRepeatCount()==0 && CarlGamepad.isController(d)) {
            if(assign("K"+event.getKeyCode(),event.getDeviceId()))return true;
        }
        return super.dispatchKeyEvent(event);
    }
    private boolean captureMotion(MotionEvent event) {
        InputDevice d=event.getDevice();
        if(pendingAction!=null && CarlGamepad.isController(d) && event.getActionMasked()==MotionEvent.ACTION_MOVE) {
            int[] axes={MotionEvent.AXIS_LTRIGGER,MotionEvent.AXIS_RTRIGGER,
                    MotionEvent.AXIS_HAT_X,MotionEvent.AXIS_HAT_Y};
            for(int axis:axes) {
                if(d.getMotionRange(axis,InputDevice.SOURCE_JOYSTICK)==null) continue;
                float value=event.getAxisValue(axis);
                if(Math.abs(value)>.78f) {
                    if(assign("AX"+axis+(value>0?"+":"-"),event.getDeviceId()))return true;
                }
            }
        }
        return false;
    }
    @Override public boolean onGenericMotionEvent(MotionEvent event) {
        return captureMotion(event) || super.onGenericMotionEvent(event);
    }
}
