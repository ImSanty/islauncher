package dev.voxelite.launcher.core.launch;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * T3.8/T3.12: `neoforgeVersionToMinecraft` — snapshot `0.x`, 4-parts 2026+ con
 * sufijo `+snapshot-N`/`+pre-N`, y 3-parts clásico (`21.x` → `1.21.x`).
 */
class NeoForgeVersionTest {

    @Test
    void snapshotConPrefijoCero() {
        assertEquals("25w14craftmine", NeoForge.neoforgeVersionToMinecraft("0.25w14craftmine.3-beta"));
    }

    @Test
    void cuatroPartesConSufijo() {
        assertEquals("26.1-snapshot-1", NeoForge.neoforgeVersionToMinecraft("26.1.0.0-alpha.1+snapshot-1"));
        assertEquals("26.1-pre-3", NeoForge.neoforgeVersionToMinecraft("26.1.0.0-alpha.15+pre-3"));
        // sin sufijo snapshot/pre: solo major.minor (parts[2] == "0" se omite)
        assertEquals("26.1", NeoForge.neoforgeVersionToMinecraft("26.1.0.1-beta"));
        // parts[2] != "0" entra al resultado
        assertEquals("26.1.1", NeoForge.neoforgeVersionToMinecraft("26.1.1.0-beta"));
    }

    @Test
    void tresPartesClasico() {
        assertEquals("1.21.4", NeoForge.neoforgeVersionToMinecraft("21.4.121"));
        assertEquals("1.21", NeoForge.neoforgeVersionToMinecraft("21.0.143"));
    }

    @Test
    void menosDeTresPartesDevuelveNull() {
        assertNull(NeoForge.neoforgeVersionToMinecraft("1.20"));
    }
}
