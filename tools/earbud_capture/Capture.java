package moe.chenxy.oppopods.capture;

import android.app.BroadcastOptions;
import android.app.Instrumentation;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.*;
import android.os.*;
import java.io.*;
import java.util.*;

/** Temporary test instrument. Observes the app's existing RFCOMM debug stream; never sends a pod command. */
public final class Capture extends Instrumentation {
    static final String ACTION = "chen.action.oppopods.rfcomm_log";
    static final String FILE = "oppo-lab-capture.tsv";
    final Map<String,String> targets = new HashMap<>();
    PrintWriter out;
    long start;
    int rows;

    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }

    private void logSwitch(boolean enabled) {
        Intent i = new Intent(ACTION + (enabled ? "_connect" : "_disconnect"))
            .setPackage("com.android.bluetooth").addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
        getTargetContext().sendBroadcast(i, null,
            BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle());
    }

    // Single, complete application frames only. No user names, MACs, paired hosts, EQ names or voice data.
    static boolean allowed(String hex) {
        if (!hex.matches("AA[0-9A-F]{16,1022}") || (hex.length() & 1) != 0) return false;
        int pos = 2, len = 0, shift = 0, part;
        do {
            if (shift > 7) return false;
            part = Integer.parseInt(hex.substring(pos,pos+2),16);
            len |= (part & 127) << shift;
            pos += 2;
            shift += 7;
        } while ((part & 128) != 0);
        if (len < 7 || pos+len*2 != hex.length() || !hex.startsWith("0000",pos)) return false;
        pos += 4;
        int cmd = Integer.parseInt(hex.substring(pos+2,pos+4)+hex.substring(pos,pos+2),16) & 0x7fff;
        if (Integer.parseInt(hex.substring(pos+8,pos+10)+hex.substring(pos+6,pos+8),16) != len-7) return false;
        String body = hex.substring(pos+10);
        switch (cmd) {
            case 0x0100: case 0x0101: case 0x0103: case 0x0106: case 0x0109: case 0x010b:
            case 0x010c: case 0x010d: case 0x010f: case 0x0114: case 0x0123: case 0x012a:
            case 0x0200: case 0x0201: case 0x0205: case 0x0503: case 0x0510:
            case 0x0504: return true;
            case 0x0403: // Dual device, Hi-Res, Clip2 spatial, or ACK.
                return body.matches("(11|18|1B)0[01]|[0-9A-F]{2}");
            case 0x0404: case 0x0406: case 0x0422:
                return body.length() <= 16;
            case 0x0105: return body.length() <= 4 || body.substring(4).matches("(3[0-9]|2C|2E|00|20)+");
            case 0x0204: return body.matches("0[12359].*");
            default: return false;
        }
    }

    final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            String tag = i.getStringExtra("tag"), msg = i.getStringExtra("message");
            if (!("RFCOMM/RX".equals(tag) || "RFCOMM/TX".equals(tag)) ||
                msg == null || !msg.startsWith("[") || msg.indexOf("] ") != 18) return;
            String id = targets.get(msg.substring(1,18));
            if (id == null) return;
            String hex = msg.substring(20);
            if (!allowed(hex) || rows >= 3000) return;
            out.println((SystemClock.elapsedRealtime()-start)+"\t"+id+"\t"+tag.substring(7)+"\t"+hex);
            rows++;
        }
    };

    @Override public void onStart() {
        Context app = getTargetContext();
        Bundle result = new Bundle();
        boolean registered = false;
        File stop = new File(app.getFilesDir(), FILE+".stop");
        try {
            for (BluetoothDevice device : app.getSystemService(BluetoothManager.class).getAdapter().getBondedDevices()) {
                String name = device.getName();
                if ("OPPO Enco X3".equals(name)) targets.put(device.getAddress(),"067410");
                if ("OPPO Enco Clip2".equals(name)) targets.put(device.getAddress(),"06E010");
            }
            if (targets.isEmpty()) throw new IOException("no target");
            if (stop.exists()) throw new IOException("stale stop");
            if (!new File(app.getFilesDir(), FILE).createNewFile()) throw new IOException("existing capture");
            out = new PrintWriter(app.openFileOutput(FILE, Context.MODE_PRIVATE), true);
            start = SystemClock.elapsedRealtime();
            app.registerReceiver(receiver, new IntentFilter(ACTION), "android.permission.BLUETOOTH_PRIVILEGED",
                null, Context.RECEIVER_EXPORTED);
            registered = true;
            logSwitch(true);
            out.println("# targets " + new TreeSet<>(targets.values()));
            // The Bluetooth process can replay recent logs on subscription. Ignore the initial backlog on import.
            while (!stop.exists() && SystemClock.elapsedRealtime()-start < 1200000) SystemClock.sleep(200);
        } catch (Exception e) {
            result.putString("error",e.getClass().getSimpleName());
        } finally {
            if (registered) {
                logSwitch(false);
                runOnMainSync(() -> app.unregisterReceiver(receiver));
            }
            if (out != null) out.close();
            result.putInt("frames", rows);
            finish(result.containsKey("error") ? 0 : -1, result);
        }
    }
}
