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
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import java.util.Map;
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
        title("CONTROLE FÍSICO / PS2 USB",24);
        title("Compatibilidade HID para controles comuns e adaptadores PS2→USB conectados por USB-C OTG. O Android precisa publicar o adaptador como joystick ou HID de controle.",13);
        addUsbDiagnostics();
        if (hasMicrontekUsb()) addMicrontekMappings();
        if(devices.isEmpty()) {
            if (hasMicrontekUsb()) {
                title("Microntek USB Joystick 0079:0006 encontrado no barramento. Mesmo sem aparecer no InputManager, o launcher tentará ler os relatórios HID diretamente após a autorização USB do Android.",16);
            } else {
                title("Nenhum controle de jogo exposto pelo Android. Veja abaixo se o adaptador apareceu no barramento USB.",16);
            }
            button("ATUALIZAR DISPOSITIVOS",this::refresh);
            addCompatibilityOptions();
            return;
        }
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
        title("Esquerdo: movimento WASD. Direito: câmera/mouse. Zona morta ajustável; o analógico direito permite selecionar o par de eixos usado pelo adaptador.",13);
        addCompatibilityOptions();
        final int sens=getSharedPreferences("carl_gamepad",MODE_PRIVATE).getInt("sensitivity",100);
        button("Velocidade da câmera: "+sens+"%",()->{
            String[] values={"50%","75%","100%","125%","150%","200%"}; int[] n={50,75,100,125,150,200};
            new AlertDialog.Builder(this).setTitle("Sensibilidade do analógico direito")
                .setItems(values,(d,i)->{ getSharedPreferences("carl_gamepad",MODE_PRIVATE).edit().putInt("sensitivity",n[i]).apply();refresh(); })
                .show();
        });
        title("BOTÕES MAPEADOS",18);
        String[] known={"K96","K97","K99","K100","K102","K103","K104","K105","K106","K107","K108","K109","K19","K20","K21","K22","AX17+","AX18+","AX22+","AX23+","AX15-","AX15+","AX16-","AX16+",
                "K188","K189","K190","K191","K192","K193","K194","K195","K196","K197","K198","K199","K200","K201","K202","K203"};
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
    private boolean hasMicrontekUsb() {
        UsbManager usbManager = (UsbManager)getSystemService(Context.USB_SERVICE);
        if (usbManager == null) return false;
        for (UsbDevice usb : usbManager.getDeviceList().values()) {
            if (CarlUsbHidGamepad.isSupported(usb)) return true;
        }
        return false;
    }

    private String usbActionName(String action) {
        for (int i = 0; i < CarlGamepad.CODES.length; i++) {
            if (CarlGamepad.CODES[i].equals(action)) return CarlGamepad.FUNCTIONS[i];
        }
        return "Nenhuma";
    }

    private void addMicrontekMappings() {
        title("MAPEAMENTO USB MICRONTEK • 0079:0006",18);
        title("Mapeamento próprio para leitura USB HID direta. Não depende de o Android criar um dispositivo de entrada.",13);
        String[] physical = {
                "USB_B0","USB_B1","USB_B2","USB_B3","USB_B4","USB_B5",
                "USB_B6","USB_B7","USB_B8","USB_B9","USB_B10","USB_B11",
                "USB_HAT_UP","USB_HAT_DOWN","USB_HAT_LEFT","USB_HAT_RIGHT"
        };
        for (String input : physical) {
            String action = CarlGamepad.usbBinding(this, input);
            button(CarlGamepad.usbInputName(input) + " → " + usbActionName(action) + " • Alterar",
                    () -> new AlertDialog.Builder(this)
                            .setTitle("Configurar " + CarlGamepad.usbInputName(input))
                            .setItems(CarlGamepad.FUNCTIONS, (dialog, which) -> {
                                CarlGamepad.usbBind(this, input, CarlGamepad.CODES[which]);
                                refresh();
                            }).show());
        }
    }

    private void addCompatibilityOptions() {
        title("COMPATIBILIDADE COM ADAPTADORES GENÉRICOS",18);
        android.content.SharedPreferences p = getSharedPreferences("carl_gamepad", MODE_PRIVATE);
        String mode = p.getString("right_stick_axes", "AUTO");
        String[] labels = {"Automático (Z/RZ, depois RX/RY)", "RX / RY (alguns adaptadores PS2)", "Z / RZ (padrão Android)"};
        int selectedMode = "RX_RY".equals(mode) ? 1 : "Z_RZ".equals(mode) ? 2 : 0;
        button("EIXOS DO ANALÓGICO DIREITO: " + labels[selectedMode], () ->
                new AlertDialog.Builder(this).setTitle("Eixos do analógico direito")
                        .setSingleChoiceItems(labels, selectedMode, (dialog, which) -> {
                            String value = which == 1 ? "RX_RY" : which == 2 ? "Z_RZ" : "AUTO";
                            p.edit().putString("right_stick_axes", value).apply();
                            dialog.dismiss(); refresh();
                        }).setNegativeButton("Cancelar", null).show());
        int deadzone = p.getInt("deadzone", 20);
        button("ZONA MORTA DOS ANALÓGICOS: " + deadzone + "%", () ->
                new AlertDialog.Builder(this).setTitle("Zona morta")
                        .setItems(new String[]{"10%", "15%", "20%", "25%", "30%"},
                                (dialog, which) -> {
                                    int[] values = {10,15,20,25,30};
                                    p.edit().putInt("deadzone", values[which]).apply();
                                    refresh();
                                }).show());
        button("ATUALIZAR DISPOSITIVOS USB / HID", this::refresh);
    }

    private void addUsbDiagnostics() {
        title("BARRAMENTO USB / OTG",18);
        UsbManager usbManager = (UsbManager)getSystemService(Context.USB_SERVICE);
        Map<String, UsbDevice> usbDevices = usbManager == null ? null : usbManager.getDeviceList();
        if (usbDevices == null || usbDevices.isEmpty()) {
            title("Nenhum dispositivo USB conectado foi listado pelo Android. Confira se o adaptador USB-C está em modo OTG/host.",13);
        } else {
            for (Map.Entry<String, UsbDevice> entry : usbDevices.entrySet()) {
                UsbDevice usb = entry.getValue();
                String manufacturer = usb.getManufacturerName();
                String product = usb.getProductName();
                String usbLabel = (manufacturer == null ? "" : manufacturer + " ")
                        + (product == null ? usb.getDeviceName() : product);
                title("USB: " + usbLabel + " • VID " + String.format("%04X", usb.getVendorId())
                        + " / PID " + String.format("%04X", usb.getProductId()),13);
                if (CarlUsbHidGamepad.isSupported(usb)) {
                    title("MICRONTEK 0079:0006 reconhecido • compatibilidade USB HID direta disponível.",13);
                    title(usbManager.hasPermission(usb)
                            ? "Permissão USB concedida ao CARLBOOTSTRAP."
                            : "A autorização USB será solicitada pelo launcher ao retomar o jogo.",12);
                }
                for (int i=0; i<usb.getInterfaceCount(); i++) {
                    UsbInterface face = usb.getInterface(i);
                    String type = face.getInterfaceClass() == UsbConstants.USB_CLASS_HID
                            ? "HID" : "classe " + face.getInterfaceClass();
                    title("Interface " + i + ": " + type + " • endpoints "
                            + face.getEndpointCount(),11);
                }
            }
        }
        title("DISPOSITIVOS DE ENTRADA ANDROID",18);
        int count = 0;
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice input = InputDevice.getDevice(id);
            if (input == null || input.isVirtual()) continue;
            count++;
            title((CarlGamepad.isController(input) ? "CONTROLE" : "HID / OUTRO")
                    + ": " + input.getName() + " • fontes 0x"
                    + Integer.toHexString(input.getSources()) + " • VID "
                    + input.getVendorId() + " PID " + input.getProductId(),12);
        }
        if (count == 0) title("Nenhum dispositivo físico de entrada foi publicado pelo Android.",12);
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
                    MotionEvent.AXIS_GAS,MotionEvent.AXIS_BRAKE,
                    MotionEvent.AXIS_HAT_X,MotionEvent.AXIS_HAT_Y};
            for(int axis:axes) {
                if(!CarlGamepad.hasAxis(d,axis)) continue;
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
