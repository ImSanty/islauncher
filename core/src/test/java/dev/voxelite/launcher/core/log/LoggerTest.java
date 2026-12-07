package dev.voxelite.launcher.core.log;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.voxelite.launcher.core.log.Logger.LogSink;

/**
 * X5: un solo canal de salida (la consola se imprime UNA vez, no plain+ANSI)
 * y swap atómico de sinks (un `emit` concurrente nunca ve la lista vacía:
 * cada mensaje llega a exactamente un sink).
 */
class LoggerTest {

    private static final String ESC = String.valueOf((char) 27);

    private List<LogSink> restorePoint;

    @BeforeEach
    void isolate() {
        // Guarda el canal actual y lo reemplaza por un noop para aislar tests
        restorePoint = Logger.setSinks((level, name, ansi, message) -> { });
    }

    @AfterEach
    void restore() {
        // El canal por defecto = [CONSOLE_SINK] (índice 0 de la lista guardada)
        if (restorePoint != null && !restorePoint.isEmpty()) {
            Logger.setSinks(restorePoint.get(0));
        }
    }

    @Test
    void consolaPorDefectoImprimeUnaVezConAnsi() {
        Logger.setSinks(restorePoint.get(0)); // reactiva el canal por defecto
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        PrintStream original = System.out;
        System.setOut(new PrintStream(buf, true));
        try {
            new Logger("test", "red").log("hola");
        } finally {
            System.setOut(original);
        }
        String out = buf.toString();
        assertEquals(1, out.lines().count(),
            "X5: un solo canal — antes se imprimía dos veces (plain + ANSI)");
        assertTrue(out.contains("[test]: hola"));
        assertTrue(out.contains(ESC + "[31m"), "el color ANSI del Logger se conserva");
    }

    @Test
    void setSinkSilenciaLaConsola() {
        List<String> received = new CopyOnWriteArrayList<>();
        Logger.setSink((level, name, ansi, message) -> received.add(name + "|" + message));
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        PrintStream original = System.out;
        System.setOut(new PrintStream(buf, true));
        try {
            new Logger("ui", null).info("mensaje");
        } finally {
            System.setOut(original);
        }
        assertEquals(List.of("ui|mensaje"), received);
        assertEquals("", buf.toString().trim(),
            "X5: sin ruido ANSI permanente tras reemplazar el sink");
    }

    @Test
    void addSinkEspejaSinCortarLaConsola() {
        Logger.setSinks(restorePoint.get(0)); // consola como canal único
        List<String> received = new CopyOnWriteArrayList<>();
        Logger.addSink((level, name, ansi, message) -> received.add(message));
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        PrintStream original = System.out;
        System.setOut(new PrintStream(buf, true));
        try {
            new Logger("dbg", null).warn("alarma");
        } finally {
            System.setOut(original);
        }
        assertEquals(List.of("alarma"), received,
            "la ventana de debug también recibe (espejo del addSink)");
        assertEquals(1, buf.toString().lines().count(),
            "la consola sigue imprimiendo una sola vez");
    }

    @Test
    void swapAtomicoNuncaPierdeMensajes() throws Exception {
        int threads = 4;
        int porThread = 250;
        List<String> sinkA = new CopyOnWriteArrayList<>();
        List<String> sinkB = new CopyOnWriteArrayList<>();
        LogSink a = (level, name, ansi, message) -> sinkA.add(message);
        LogSink b = (level, name, ansi, message) -> sinkB.add(message);
        Logger.setSink(a);

        Logger logger = new Logger("race", null);
        CountDownLatch done = new CountDownLatch(threads);
        for (int t = 0; t < threads; t++) {
            new Thread(() -> {
                for (int i = 0; i < porThread; i++) {
                    logger.log("m" + i);
                }
                done.countDown();
            }).start();
        }
        // Swap continuo mientras emite: con clear+add había una ventana donde
        // `emit` veía la lista vacía y perdía mensajes
        Thread swapper = new Thread(() -> {
            for (int i = 0; i < 2000; i++) {
                Logger.setSink(i % 2 == 0 ? b : a);
            }
        });
        swapper.start();
        assertTrue(done.await(10, TimeUnit.SECONDS), "los emitters terminaron a tiempo");
        swapper.join();
        assertEquals(threads * porThread, sinkA.size() + sinkB.size(),
            "X5: cada mensaje llegó a exactamente un sink (swap atómico)");
    }
}