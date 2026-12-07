package dev.voxelite.launcher.core.status;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * SLP client (T1.6) — Server List Ping sobre TCP, con handshake y request
 * igual al `StatusServer/status.js` del original (protocol varint 0, string ip,
 * ushort port, varint 1; luego packet varint 0). Timeout 3000 ms por getStatus.
 */
public class StatusServer {

    private static final int DEFAULT_TIMEOUT_MS = 3000;
    /** Límite del protocolo MC: el varint de length llega hasta 2^21-1. */
    private static final int MAX_PAYLOAD = (1 << 21) - 1;

    private final String ip;
    private final int port;

    public StatusServer(String ip, int port) {
        this.ip = ip;
        this.port = port;
    }

    public StatusServer(String ip) {
        this(ip, 25565);
    }

    /** @throws IOException si el servidor no responde (el reject {error} del original). */
    public ServerStatus getStatus() throws IOException {
        return getStatus(DEFAULT_TIMEOUT_MS);
    }

    public ServerStatus getStatus(int timeoutMs) throws IOException {
        long start = System.currentTimeMillis();
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(ip, port), timeoutMs);
            socket.setSoTimeout(timeoutMs);

            java.io.OutputStream out = socket.getOutputStream();
            out.write(packet(varint(0), varint(0), string(ip), uShort(port), varint(1)));
            out.write(packet(varint(0)));
            out.flush();

            DataInputStream in = new DataInputStream(socket.getInputStream());
            int length = readVarint(in);
            // X7: el length lo controla el servidor remoto — sin cap, el
            // overflow del shift lo negativeaba (NegativeArraySizeException)
            // o un valor gigante pedía OOM.
            if (length < 0 || length > MAX_PAYLOAD) {
                throw new IOException("longitud de packet inválida: " + length);
            }
            byte[] payload = new byte[length];
            in.readFully(payload);
            long end = System.currentTimeMillis();

            ByteArrayInputStream bin = new ByteArrayInputStream(payload);
            readVarint(bin); // packet id (0)
            int jsonLength = readVarint(bin);
            if (jsonLength < 0 || jsonLength > MAX_PAYLOAD) {
                throw new IOException("longitud de JSON inválida: " + jsonLength);
            }
            byte[] jsonBytes = bin.readNBytes(jsonLength);
            // X7: readNBytes trunca en EOF sin avisar → el parse caía en
            // JsonSyntaxException (runtime) sin contexto del protocolo.
            if (jsonBytes.length != jsonLength) {
                throw new IOException("JSON truncado: " + jsonBytes.length + " de " + jsonLength + " bytes");
            }

            JsonObject json = JsonParser.parseString(new String(jsonBytes, StandardCharsets.UTF_8)).getAsJsonObject();
            Integer players = json.has("players") && json.getAsJsonObject("players").has("online")
                ? json.getAsJsonObject("players").get("online").getAsInt()
                : null;
            Integer playersMax = json.has("players") && json.getAsJsonObject("players").has("max")
                ? json.getAsJsonObject("players").get("max").getAsInt()
                : null;
            String version = json.has("version") && json.getAsJsonObject("version").has("name")
                ? json.getAsJsonObject("version").get("name").getAsString()
                : null;
            // X7: `"favicon": null` (JsonNull) → getAsString() tiraba
            // UnsupportedOperationException; null-safe como los demás campos.
            String icon = json.has("favicon") && !json.get("favicon").isJsonNull()
                ? json.get("favicon").getAsString() : null;

            return new ServerStatus(true, (int) (end - start), players, playersMax, icon, version);
        } catch (SocketTimeoutException e) {
            throw new IOException("Socket timed out when connecting to " + ip + ":" + port, e);
        } catch (RuntimeException e) {
            // X7: JSON malformado o tipos inesperados del servidor remoto
            // (JsonSyntaxException, UnsupportedOperationException,
            // NumberFormatException…) escapaban como runtime — hoy solo el
            // catch(Exception) de pollCycle los contenía. Todo fallo de la
            // respuesta remota sale como IOException declarada.
            throw new IOException("respuesta de status malformada de " + ip + ":" + port, e);
        }
    }

    // --- varint (formato MC packet, identico al writeletInt/readletInt del original) ---

    static byte[] varint(int val) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        while (true) {
            int byteVal = val & 0x7F;
            if ((val & ~0x7F) == 0) {
                out.write(byteVal);
                return out.toByteArray();
            }
            out.write(byteVal | 0x80);
            val >>>= 7;
        }
    }

    static byte[] string(String s) {
        byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
        return concat(varint(bytes.length), bytes);
    }

    static byte[] uShort(int val) {
        return new byte[] { (byte) (val >> 8), (byte) (val & 0xFF) };
    }

    static byte[] concat(byte[]... parts) {
        int total = 0;
        for (byte[] p : parts) {
            total += p.length;
        }
        byte[] out = new byte[total];
        int pos = 0;
        for (byte[] p : parts) {
            System.arraycopy(p, 0, out, pos, p.length);
            pos += p.length;
        }
        return out;
    }

    /** packet = varint(len) + payload. */
    static byte[] packet(byte[]... payload) {
        byte[] body = concat(payload);
        return concat(varint(body.length), body);
    }

    /**
     * Varint MC, unificado (X7: había dos duplicados —DataInputStream con
     * IOException, ByteArrayInputStream con RuntimeException—). Cap de 5
     * bytes: más que eso el shift overfloweaba el int (valor negativo o
     * gigante controlado por el remoto).
     */
    static int readVarint(java.io.InputStream in) throws IOException {
        int val = 0;
        int count = 0;
        int b;
        while (true) {
            b = in.read();
            if (b == -1) {
                throw new IOException("unexpected EOF reading varint");
            }
            if (count == 5) {
                throw new IOException("varint de más de 5 bytes");
            }
            val |= (b & 0x7F) << (count * 7);
            count++;
            if ((b & 0x80) == 0) {
                break;
            }
        }
        return val;
    }
}
