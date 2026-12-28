package git.artdeell.dnbootstrap;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.util.Log;
import android.view.InputDevice;
import java.util.Arrays;
import java.util.Map;

/**
 * USB-host fallback for the Microntek/DragonRise 0079:0006 PS2-style HID adapter.
 *
 * It reads the adapter's 8-byte interrupt-IN reports directly when Android does not
 * publish it through InputManager. This is an app-level USB HID reader, not a kernel
 * driver and it does not require root.
 */
public final class CarlUsbHidGamepad {
    public static final String TAG = "CARLBOOTSTRAP";
    public static final int VENDOR_ID = 0x0079;
    public static final int PRODUCT_ID = 0x0006;
    private static final String ACTION_PERMISSION =
            "git.artdeell.dnbootstrap.action.MICRONTEK_USB_PERMISSION";

    public interface Listener {
        void onReport(byte[] report);
        void onStatus(String status);
    }

    private final Context context;
    private final UsbManager usbManager;
    private final Listener listener;
    private boolean receiverRegistered;
    private boolean paused = true;
    private String permissionRequestedFor;
    private volatile boolean reading;
    private volatile UsbDeviceConnection connection;
    private UsbInterface claimedInterface;
    private UsbDevice currentDevice;
    private UsbEndpoint inputEndpoint;
    private Thread readerThread;

    public CarlUsbHidGamepad(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
        this.usbManager = (UsbManager) this.context.getSystemService(Context.USB_SERVICE);
    }

    public static boolean isSupported(UsbDevice device) {
        return device != null
                && device.getVendorId() == VENDOR_ID
                && device.getProductId() == PRODUCT_ID;
    }

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context ignored, Intent intent) {
            String action = intent.getAction();
            if (ACTION_PERMISSION.equals(action)) {
                UsbDevice device = getUsbDevice(intent);
                boolean granted = intent.getBooleanExtra(
                        UsbManager.EXTRA_PERMISSION_GRANTED, false);
                if (device != null && isSupported(device) && granted && !paused) {
                    permissionRequestedFor = null;
                    openDevice(device);
                } else if (device != null && isSupported(device)) {
                    status("Permissão USB não concedida para Microntek 0079:0006.");
                }
            } else if (UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(action)) {
                scan();
            } else if (UsbManager.ACTION_USB_DEVICE_DETACHED.equals(action)) {
                UsbDevice device = getUsbDevice(intent);
                if (device != null && currentDevice != null
                        && device.getDeviceName().equals(currentDevice.getDeviceName())) {
                    stopReader();
                    status("Microntek USB desconectado.");
                }
                scan();
            }
        }
    };

    @SuppressWarnings("deprecation")
    private UsbDevice getUsbDevice(Intent intent) {
        if (Build.VERSION.SDK_INT >= 33) {
            return intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice.class);
        }
        return intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
    }

    private void registerReceiver() {
        if (receiverRegistered) return;
        IntentFilter filter = new IntentFilter(ACTION_PERMISSION);
        filter.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        filter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            context.registerReceiver(receiver, filter);
        }
        receiverRegistered = true;
    }

    public synchronized void resume() {
        paused = false;
        registerReceiver();
        scan();
    }

    public synchronized void pause() {
        paused = true;
        stopReader();
        if (receiverRegistered) {
            try { context.unregisterReceiver(receiver); } catch (IllegalArgumentException ignored) { }
            receiverRegistered = false;
        }
    }

    private void status(String message) {
        Log.i(TAG, "Microntek USB HID: " + message);
        if (listener != null) listener.onStatus(message);
    }

    private boolean alreadyPublishedByAndroid(UsbDevice usbDevice) {
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice input = InputDevice.getDevice(id);
            if (input != null && input.getVendorId() == usbDevice.getVendorId()
                    && input.getProductId() == usbDevice.getProductId()) {
                return true;
            }
        }
        return false;
    }

    private synchronized void scan() {
        if (paused || usbManager == null) return;
        Map<String, UsbDevice> devices = usbManager.getDeviceList();
        UsbDevice match = null;
        if (devices != null) {
            for (UsbDevice device : devices.values()) {
                if (isSupported(device)) {
                    match = device;
                    break;
                }
            }
        }
        if (match == null) {
            if (currentDevice != null) stopReader();
            status("USB Host não listou o dispositivo 0079:0006.");
            return;
        }

        if (alreadyPublishedByAndroid(match)) {
            stopReader();
            status("Adaptador 0079:0006 já aparece no InputManager; desativando leitura direta e usando a entrada Android normal.");
            return;
        }
        if (connection != null && currentDevice != null
                && currentDevice.getDeviceName().equals(match.getDeviceName())) {
            return;
        }
        if (usbManager.hasPermission(match)) {
            permissionRequestedFor = null;
            openDevice(match);
        } else if (!match.getDeviceName().equals(permissionRequestedFor)) {
            requestPermission(match);
        }
    }

    private void requestPermission(UsbDevice device) {
        try {
            Intent intent = new Intent(ACTION_PERMISSION);
            intent.setPackage(context.getPackageName());
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_MUTABLE;
            PendingIntent pending = PendingIntent.getBroadcast(context, 79006, intent, flags);
            permissionRequestedFor = device.getDeviceName();
            status("Solicitando autorização Android para ler o controle Microntek 0079:0006.");
            usbManager.requestPermission(device, pending);
        } catch (RuntimeException error) {
            status("Falha ao solicitar permissão USB: " + error.getMessage());
        }
    }

    private synchronized void openDevice(UsbDevice device) {
        if (paused || usbManager == null || !usbManager.hasPermission(device)) return;
        stopReader();

        UsbInterface hid = null;
        UsbEndpoint in = null;
        for (int i = 0; i < device.getInterfaceCount(); i++) {
            UsbInterface candidate = device.getInterface(i);
            if (candidate.getInterfaceClass() != UsbConstants.USB_CLASS_HID) continue;
            for (int e = 0; e < candidate.getEndpointCount(); e++) {
                UsbEndpoint endpoint = candidate.getEndpoint(e);
                if (endpoint.getDirection() == UsbConstants.USB_DIR_IN
                        && endpoint.getType() == UsbConstants.USB_ENDPOINT_XFER_INT) {
                    hid = candidate;
                    in = endpoint;
                    break;
                }
            }
            if (hid != null) break;
        }

        if (hid == null || in == null) {
            status("Microntek encontrado, mas não há interface HID com endpoint interrupt-IN.");
            return;
        }

        UsbDeviceConnection opened = usbManager.openDevice(device);
        if (opened == null) {
            status("Android não abriu o dispositivo USB Microntek.");
            return;
        }
        if (!opened.claimInterface(hid, true)) {
            opened.close();
            status("Não foi possível assumir a interface HID do Microntek.");
            return;
        }

        final UsbEndpoint selectedEndpoint = in;
        currentDevice = device;
        claimedInterface = hid;
        inputEndpoint = selectedEndpoint;
        connection = opened;
        reading = true;
        status("Controle Microntek conectado por USB HID direto • VID 0079 / PID 0006.");
        readerThread = new Thread(() -> readReports(opened, selectedEndpoint), "CarlMicrontekHID");
        readerThread.setDaemon(true);
        readerThread.start();
    }

    private void readReports(UsbDeviceConnection opened, UsbEndpoint endpoint) {
        int packetSize = Math.max(8, endpoint.getMaxPacketSize());
        byte[] buffer = new byte[packetSize];
        while (reading && connection == opened) {
            int count;
            try {
                count = opened.bulkTransfer(endpoint, buffer, buffer.length, 100);
            } catch (RuntimeException error) {
                status("Erro ao ler HID Microntek: " + error.getMessage());
                break;
            }
            if (count >= 8 && listener != null) {
                listener.onReport(Arrays.copyOf(buffer, count));
            }
        }
        if (reading && connection == opened) {
            status("Leitura USB HID Microntek encerrada.");
            stopReader();
        }
    }

    private synchronized void stopReader() {
        reading = false;
        UsbDeviceConnection oldConnection = connection;
        UsbInterface oldInterface = claimedInterface;
        connection = null;
        claimedInterface = null;
        inputEndpoint = null;
        currentDevice = null;
        Thread oldThread = readerThread;
        readerThread = null;
        if (oldThread != null) oldThread.interrupt();
        if (oldConnection != null) {
            try {
                if (oldInterface != null) oldConnection.releaseInterface(oldInterface);
            } catch (RuntimeException ignored) { }
            try { oldConnection.close(); } catch (RuntimeException ignored) { }
        }
    }
}
