package wallet.offline;

import wallet.nfc.Nfc;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Sends the NFC-compatible protobuf PaymentRequest directly to another paired wallet app over RFCOMM. */
public final class BluetoothRequestSender {
    public interface Callback {
        void onResult(boolean sent);
    }
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "wallet-bt-request-send");
        t.setDaemon(true);
        return t;
    });
    private BluetoothRequestSender() { }

    public static void send(BluetoothAdapter adapter, BluetoothDevice device,
                            byte[] paymentRequest, Callback callback) {
        EXECUTOR.execute(() -> {
            boolean sent = false;
            try {
                if (adapter == null || device == null || paymentRequest == null
                        || paymentRequest.length == 0 || paymentRequest.length > Nfc.HCE_MAX_PAYLOAD) {
                    throw new IOException("invalid_payment_request");
                }
                // Avoid a caller changing the payload while the background transfer is in progress.
                byte[] payload = Arrays.copyOf(paymentRequest, paymentRequest.length);
                try (BluetoothSocket socket = device.createInsecureRfcommSocketToServiceRecord(
                        BluetoothSupport.DIRECT_REQUEST_UUID)) {
                    socket.connect();
                    DataOutputStream output = new DataOutputStream(socket.getOutputStream());
                    DataInputStream input = new DataInputStream(socket.getInputStream());
                    output.writeUTF(BluetoothSupport.DIRECT_PAYMENT_REQUEST_MAGIC);
                    output.writeInt(payload.length);
                    output.write(payload);
                    output.flush();
                    // Success means the receiving wallet app accepted the payload and dispatched
                    // it into the same SendActivity PaymentRequest parser used by NFC.
                    sent = input.readBoolean();
                }
            } catch (Exception ignored) {
                // The caller presents a localized success/failure state; never forward raw exceptions.
            }
            if (callback != null) callback.onResult(sent);
        });
    }

}
