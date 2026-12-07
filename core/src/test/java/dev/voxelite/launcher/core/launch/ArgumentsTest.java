package dev.voxelite.launcher.core.launch;

import java.util.List;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

import dev.voxelite.launcher.core.auth.AuthUser;
import dev.voxelite.launcher.core.launch.MinecraftModels.VersionJson;

/**
 * T3.10/T3.12: `GetGameArguments` (placeholders, dedupe por loader, `--width/
 * --height`, GAME_ARGS), `GetJVMArguments` (core list exacta, osSpecific,
 * bypassOffline, nativesList, log4j, default-user-jvm con key dedupe) y
 * `GetClassPath` (dedupe semver `1.14.4-1.18.2`+windows, skips por rules/
 * natives, log4j loader, jar final if/else-if, `-cp` y mainClass).
 */
class ArgumentsTest {

    private static final String PATH = "C:/fakepath";
    private static final AuthUser AUTH
        = new AuthUser("tok", "ctok", "uuid1", "Steve", "{}", null, null, null, null, null);

    private static LaunchOptions base() {
        LaunchOptions o = new LaunchOptions();
        o.path = PATH;
        o.authenticator = AUTH;
        return o;
    }

    private static VersionJson json(String text) {
        return new Gson().fromJson(text, VersionJson.class);
    }

    @Test
    void gamePlaceholdersDedupeYScreen() {
        String mcArgs = "--username ${auth_player_name} --version ${version_name} "
            + "--gameDir ${game_directory} --assetsDir ${assets_root} --uuid ${auth_uuid} "
            + "--accessToken ${auth_access_token} --xuid ${auth_xuid} --userType ${user_type} "
            + "--tlink ${auth_session} --clientId ${clientid} --userProperties ${user_properties} "
            + "--assetIndex ${assets_index_name} --versionType ${version_type}";
        VersionJson json = json("""
            {"id":"1.16.5","type":"release","assets":"1.13",
             "mainClass":"net.minecraft.client.main.Main",
             "assetIndex":{"id":"idx1","url":"u","sha1":"s","size":1,"totalSize":0},
             "minecraftArguments":"MCARGS"}
            """.replace("MCARGS", mcArgs));
        JsonObject loader = JsonParser.parseString(
            "{\"minecraftArguments\":\"--extra 1 --username Steve2\",\"id\":\"1.16.5-fabric\"}")
            .getAsJsonObject();

        LaunchOptions o = base();
        o.instance = "Inst";
        o.screen = new LaunchOptions.ScreenOptions(800, 600, false);
        o.gameArgs = List.of("--foo");

        List<String> game = new Arguments(o).getArguments(json, loader).game();
        assertEquals(List.of(
            "--username", "Steve",
            "--version", "1.16.5-fabric",
            "--gameDir", "C:/fakepath/instances/Inst",
            "--assetsDir", "C:/fakepath/assets",
            "--uuid", "uuid1",
            "--accessToken", "tok",
            "--xuid", "tok", // sin xboxAccount → accessToken
            "--userType", "Xbox", // id empieza con 1.16
            "--tlink", "tok",
            "--clientId", "ctok",
            "--userProperties", "{}",
            "--assetIndex", "idx1",
            "--versionType", "release",
            "--extra", "1",
            // "--username" del loader se dedupeó; "Steve2" es nuevo
            "Steve2",
            "--width", "800", "--height", "600",
            "--foo"), game);
    }

    @Test
    void jvmCoreListExactaConLog4jYUserArgs() {
        VersionJson json = json("""
            {"id":"1.16.5","type":"release","assets":"1.13",
             "minecraftArguments":"x",
             "logging":{"client":{"argument":"-Dlog4j.configurationFile=${path}",
               "file":{"id":"client-1.12.xml","sha1":"l","size":1,"url":"lu"}}}}
            """);
        LaunchOptions o = base();
        o.jvmArgs = List.of("-Xcustom");

        List<String> jvm = new Arguments(o).getArguments(json, null).jvm();
        List<String> nativesDir = List.of(
            "C:/fakepath/versions/1.16.5/natives");
        assertEquals(List.of(
            "-Xms1G", "-Xmx2G",
            "-XX:+UnlockExperimentalVMOptions",
            "-XX:G1NewSizePercent=20",
            "-XX:G1ReservePercent=20",
            "-XX:MaxGCPauseMillis=50",
            "-XX:G1HeapRegionSize=32M",
            "-Dfml.ignoreInvalidMinecraftCertificates=true",
            "-Djna.tmpdir=" + nativesDir.get(0),
            "-Dorg.lwjgl.system.SharedLibraryExtractPath=" + nativesDir.get(0),
            "-Dio.netty.native.workdir=" + nativesDir.get(0),
            // minecraftArguments presente → sin osSpecific; nativesList false
            "-Dlog4j.configurationFile=C:/fakepath/assets/log_configs/client-1.12.xml",
            "-Xcustom"), jvm);
    }

    @Test
    void jvmOsSpecificBypassOfflineYNativesList() {
        VersionJson json = json("""
            {"id":"1.20.5","type":"release","assets":"1.13","nativesList":true,
             "arguments":{"game":[{"rules":[],"value":"--modern"},"--keep"],"jvm":[]}}
            """);
        json.setNativesList(true);
        LaunchOptions o = base();
        o.bypassOffline = true;

        Arguments.Result r = new Arguments(o).getArguments(json, null);
        List<String> jvm = r.jvm();
        int winIdx = jvm.indexOf(
            "-XX:HeapDumpPath=MojangTricksIntelDriversForPerformance_javaw.exe_minecraft.exe.heapdump");
        assertTrue(winIdx > 0, "HeapDumpPath (win32) presente");
        int hostsStart = jvm.indexOf("-Dminecraft.api.auth.host=https://nope.invalid/");
        assertTrue(hostsStart > winIdx, "bypassOffline después de osSpecific");
        assertEquals("-Dminecraft.api.services.host=https://nope.invalid/", jvm.get(hostsStart + 3));
        assertEquals("-Djava.library.path=C:/fakepath/versions/1.20.5/natives",
            jvm.get(hostsStart + 4));

        // objeto {rules,value} en arguments.game → marcador null → filtrado
        assertEquals(List.of("--keep"), r.game());
    }

    @Test
    void defaultUserJvmNoDuplicaKeys() {
        VersionJson json = json("""
            {"id":"1.16.5","type":"release","assets":"1.13","minecraftArguments":"x",
             "arguments":{"game":[],"jvm":[],"default-user-jvm":[
               {"value":"-Xmx4G"},
               {"value":"-Dnew.prop=1"},
               {"value":"-Xcustom","rules":[]},
               {"value":"-Dos.only=1","rules":[{"action":"allow","os":{"name":"osx"}}]}
             ]}}
            """);
        LaunchOptions o = base();
        o.jvmArgs = List.of("-Xcustom");
        List<String> jvm = new Arguments(o).getArguments(json, null).jvm();
        assertFalse(jvm.contains("-Xmx4G"), "-Xmx4G duplica la clave -Xmx");
        assertTrue(jvm.contains("-Dnew.prop=1"));
        assertFalse(jvm.contains("-Dos.only=1"), "rule os.name osx no aplica en windows");
        // -Xcustom del usuario ya estaba → la entrada default no se repite
        assertEquals(1, jvm.stream().filter(a -> a.equals("-Xcustom")).count());
    }

    @Test
    void classpathDedupeSemverSkipsYMainClass() {
        VersionJson json = json("""
            {"id":"1.20.5","type":"release","assets":"1.13",
             "mainClass":"net.minecraft.client.main.Main",
             "libraries":[
               {"name":"org.lwjgl:lwjgl:3.3.1","rules":[{"action":"allow","os":{"name":"windows"}}]},
               {"name":"org.lwjgl:lwjgl:3.3.2"},
               {"name":"osx.only:lib:1.0","rules":[{"action":"allow","os":{"name":"osx"}}]},
               {"name":"natives.osx:lib:1.0","natives":{"osx":"native-osx"}},
               {"name":"org.apache.commons:commons-lang3:3.12.0",
                "rules":[{"action":"allow","os":{"name":"windows"}}]}
             ]}
            """);
        JsonObject loader = JsonParser.parseString("""
            {"mainClass":"net.fabricmc.knot","libraries":[
              {"name":"org.apache.logging.log4j:log4j-slf4j2-impl:2.0","loader":"C:/loader"},
              {"name":"net.fabricmc:fabric-loader:0.15.11","loader":"C:/loader"}
            ]}
            """).getAsJsonObject();

        LaunchOptions o = base();
        o.version = "1.16.4"; // soportado (1.14.4 - 1.18.2) y windows → semver gt gana
        Arguments.Result r = new Arguments(o).getArguments(json, loader);

        assertEquals(List.of("-cp",
            "C:/loader/libraries/net/fabricmc/fabric-loader/0.15.11/fabric-loader-0.15.11.jar;"
                + "C:/fakepath/libraries/org/lwjgl/lwjgl/3.3.2/lwjgl-3.3.2.jar;"
                + "C:/fakepath/libraries/org/apache/commons/commons-lang3/3.12.0/commons-lang3-3.12.0.jar;"
                + "C:/fakepath/versions/1.20.5/1.20.5.jar"),
            r.classpath());
        assertEquals("net.fabricmc.knot", r.mainClass());
    }

    @Test
    void classpathIsOldForgeGanaAMcp() {
        VersionJson json = json("{\"id\":\"1.8\",\"type\":\"release\",\"assets\":\"1.13\",\"libraries\":[]}");
        JsonObject loader = JsonParser.parseString(
            "{\"isOldForge\":true,\"jarPath\":\"C:/loader/libraries/old/forge-1.8.jar\"}")
            .getAsJsonObject();
        LaunchOptions o = base();
        o.mcp = "C:/fakepath/custom.jar";
        Arguments.Result r = new Arguments(o).getArguments(json, loader);
        assertEquals(List.of("-cp", "C:/loader/libraries/old/forge-1.8.jar"), r.classpath());
    }

    @Test
    void classpathMcpReemplazaJarYEmpiezaConCp() {
        VersionJson json = json("{\"id\":\"1.20.5\",\"type\":\"release\",\"assets\":\"1.13\","
            + "\"mainClass\":\"M\",\"libraries\":[]}");
        LaunchOptions o = base();
        o.mcp = "C:/fakepath/custom.jar";
        Arguments.Result r = new Arguments(o).getArguments(json, null);
        assertEquals(List.of("-cp", "C:/fakepath/custom.jar"), r.classpath());
        assertEquals("M", r.mainClass());
    }

    @Test
    void classpathMismoBasenameDeDistintosGruposSobreviven() {
        // L9 verify del plan: el dedupe del original comparaba el basename
        // contra rutas COMPLETAS → no-op; el port lo "arregló" deduplicando
        // por basename y perdía libs legítimas. Dos libs con mismo basename
        // de distintos grupos (rutas distintas) deben sobrevivir ambas.
        VersionJson json = json("""
            {"id":"1.20.5","type":"release","assets":"1.13",
             "libraries":[{"name":"a.b:c:1"},{"name":"d.e:c:1"}]}
            """);
        LaunchOptions o = base();
        Arguments.Result r = new Arguments(o).getArguments(json, null);
        assertEquals(List.of("-cp",
            "C:/fakepath/libraries/a/b/c/1/c-1.jar;"
                + "C:/fakepath/libraries/d/e/c/1/c-1.jar;"
                + "C:/fakepath/versions/1.20.5/1.20.5.jar"),
            r.classpath());
    }

    @Test
    void classpathDedupeRutaIdentica() {
        // la misma lib dos veces (misma ruta COMPLETA) → una sola entrada
        VersionJson json = json("""
            {"id":"1.20.5","type":"release","assets":"1.13",
             "libraries":[{"name":"a.b:c:1"},{"name":"a.b:c:1","rules":[]}]}
            """);
        LaunchOptions o = base();
        Arguments.Result r = new Arguments(o).getArguments(json, null);
        assertEquals(List.of("-cp",
            "C:/fakepath/libraries/a/b/c/1/c-1.jar;C:/fakepath/versions/1.20.5/1.20.5.jar"),
            r.classpath());
    }
}
