import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.Gson;
import dev.voxelite.launcher.core.auth.AuthUser;
import dev.voxelite.launcher.core.db.VdbCrypto;
import java.nio.file.Files;
import java.nio.file.Path;

// lee la cuenta escrita por "Electron" (Node) con el cifrado del Database original
String plain = VdbCrypto.decrypt(Files.readString(Path.of("tools/vdb-interop/auth_node.vdb")));
JsonObject row = JsonParser.parseString(plain).getAsJsonArray().get(0).getAsJsonObject();
AuthUser acc = new Gson().fromJson(row.get("json_data").getAsString(), AuthUser.class);
System.out.println("java lee cuenta de Node → id=" + row.get("id").getAsInt()
    + " name=" + acc.name() + " uuid=" + acc.uuid()
    + " meta.type=" + acc.meta().type()
    + " xuid=" + acc.xboxAccount().get("xuid").getAsLong()
    + " gamertag=" + acc.xboxAccount().get("gamertag").getAsString()
    + " skins=" + acc.profile().skins().size()
    + " refresh=" + acc.refreshToken()
    + " user_properties=" + acc.userProperties());
