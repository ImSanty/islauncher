import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.Gson;
import dev.voxelite.launcher.core.auth.AuthUser;
import dev.voxelite.launcher.core.db.VdbCrypto;
import java.nio.file.Files;
import java.nio.file.Path;

// AuthUser con la forma de Microsoft.getAccount (T2.2) — cuenta Java que el launcher Electron debe leer
JsonArray skins = new JsonArray();
JsonObject skin = new JsonObject();
skin.addProperty("id", "classic");
skin.addProperty("url", "https://textures.example/skin.png");
skin.addProperty("sha1", "aabbccdd");
skin.addProperty("size", 0);
skin.addProperty("base64", "data:image/png;base64,AAAA");
skins.add(skin);
JsonObject xbox = new JsonObject();
xbox.addProperty("xuid", 2535423982381234L);
xbox.addProperty("gamertag", "SteveG");
xbox.addProperty("ageGroup", "0");
AuthUser user = new AuthUser("mc_access", "ct-uuid", "3f2b8a6c1d4e5f60", "Steve", "{}",
    new AuthUser.Meta(null, "Xbox", System.currentTimeMillis() + 86400000L, false),
    xbox, new AuthUser.Profile(java.util.List.of(skin), java.util.List.of()), null, "msa_refresh");
String json = new Gson().toJson(user);
JsonObject row = new JsonObject();
row.addProperty("id", 1);
row.addProperty("json_data", json);
Files.writeString(Path.of("tools/vdb-interop/auth_java.vdb"),
    VdbCrypto.encrypt(new Gson().toJson(java.util.List.of(row))));
System.out.println("java escribió auth_java.vdb");
