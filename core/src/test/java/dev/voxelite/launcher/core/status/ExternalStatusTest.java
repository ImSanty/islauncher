package dev.voxelite.launcher.core.status;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Batch 3 #39 (hallazgo #4): cobertura del parseo de mcstatus.io sin red —
 * armador de address (`ip:port` solo si port != 25565, paridad del original),
 * normalización del icon a data URI, precedencia del payload de latency
 * (median > average > mean > min > max), forma de players
 * (online > connected > sample.size), normalización de negativos y contrato
 * de jsonInválido (lanza; fetch lo captura → sigue al fallback de icon).
 */
class ExternalStatusTest {

    @Test
    void addressPuertoDefaultSinSufijo() {
        assertEquals("mc.ejemplo.com", ExternalStatus.address("mc.ejemplo.com", 25565));
    }

    @Test
    void addressOtroPuertoConSufijo() {
        assertEquals("mc.ejemplo.com:25577", ExternalStatus.address("mc.ejemplo.com", 25577));
    }

    @Test
    void payloadVacioEsOfflineSinDatos() {
        ServerStatus s = ExternalStatus.parse("{}");
        assertFalse(s.online());
        assertNull(s.ping());
        assertNull(s.players());
        assertNull(s.icon());
    }

    @Test
    void iconRawSeNormalizaADataUri() {
        ServerStatus s = ExternalStatus.parse("{\"icon\":\"iVBORw0KGgo=\"}");
        assertEquals("data:image/png;base64,iVBORw0KGgo=", s.icon());
    }

    @Test
    void iconYaDataUriNoSeToca() {
        ServerStatus s = ExternalStatus.parse("{\"icon\":\"data:image/png;base64,abc\"}");
        assertEquals("data:image/png;base64,abc", s.icon());
    }

    @Test
    void iconNoPrimitivoSeIgnora() {
        ServerStatus s = ExternalStatus.parse("{\"icon\":{\"template\":\"x\"}}");
        assertNull(s.icon());
    }

    @Test
    void latencyNumeroDirecto() {
        assertEquals(Integer.valueOf(42), ExternalStatus.parse("{\"latency\":42}").ping());
    }

    @Test
    void latencyObjetoPrecedeMedianSobreElResto() {
        ServerStatus s = ExternalStatus.parse(
            "{\"latency\":{\"median\":42,\"average\":99,\"mean\":98,\"min\":40,\"max\":50}}");
        assertEquals(Integer.valueOf(42), s.ping());
    }

    @Test
    void latencyObjetoSinMedianCaeEnAverage() {
        ServerStatus s = ExternalStatus.parse("{\"latency\":{\"average\":99}}");
        assertEquals(Integer.valueOf(99), s.ping());
    }

    @Test
    void pingNegativoSeNormalizaANull() {
        assertNull(ExternalStatus.parse("{\"latency\":-5}").ping());
    }

    @Test
    void playersOnlineSobreConnectedYSample() {
        assertEquals(Integer.valueOf(10),
            ExternalStatus.parse("{\"players\":{\"online\":10,\"connected\":5}}").players());
        assertEquals(Integer.valueOf(5), ExternalStatus.parse("{\"players\":{\"connected\":5}}").players());
        assertEquals(Integer.valueOf(3), ExternalStatus.parse("{\"players\":{\"sample\":[1,2,3]}}").players());
    }

    @Test
    void playersNegativosSeNormalizanANull() {
        assertNull(ExternalStatus.parse("{\"players\":{\"online\":-1}}").players());
    }

    @Test
    void onlineSoloAceptaBooleano() {
        assertTrue(ExternalStatus.parse("{\"online\":true}").online());
        assertFalse(ExternalStatus.parse("{\"online\":\"yes\"}").online());
    }

    @Test
    void payloadCompletoMapeaTodo() {
        ServerStatus s = ExternalStatus.parse(
            "{\"online\":true,\"latency\":120,\"players\":{\"online\":7,\"max\":10},\"icon\":\"abc\"}");
        assertTrue(s.online());
        assertEquals(Integer.valueOf(120), s.ping());
        assertEquals(Integer.valueOf(7), s.players());
        assertEquals("data:image/png;base64,abc", s.icon());
    }

    @Test
    void jsonInválidoLanzaParaQueFetchLoCapture() {
        assertThrows(Exception.class, () -> ExternalStatus.parse("{no-json"));
    }
}