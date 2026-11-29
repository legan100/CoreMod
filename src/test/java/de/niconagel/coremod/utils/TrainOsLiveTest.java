package de.niconagel.coremod.utils;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.PrivateKey;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Gegen das echte trainOS, nur mit TRAINOS_API_KEY in der Umgebung (sonst übersprungen). */
class TrainOsLiveTest {

    private static final String API = "https://tfs-in-der-blockwelt.themineattack.de/api/community/users/";

    @Test
    void generatedKeyDecryptsRolesAndUnknownIs404(@TempDir Path dir) throws Exception {
        String apiKey = System.getenv("TRAINOS_API_KEY");
        assumeTrue(apiKey != null && !apiKey.isBlank());

        PrivateKey key = ResponseCrypto.loadOrCreate(dir.resolve("client_private.pem"));
        assertEquals(key, ResponseCrypto.loadOrCreate(dir.resolve("client_private.pem")), "zweites Laden liest dieselbe Datei");
        String publicKey = Base64.getEncoder().encodeToString(ResponseCrypto.publicKeyPem(key).getBytes(StandardCharsets.UTF_8));

        HttpResponse<String> known = get(API + "name/RegioTf206/roles", apiKey, publicKey);
        assertEquals(200, known.statusCode(), known.body());
        JsonObject root = JsonParser.parseString(known.body()).getAsJsonObject();
        JsonObject payload = root.getAsJsonObject("payload");
        String plain = ResponseCrypto.decrypt(key, payload.get("encrypted_key").getAsString(), payload.get("iv").getAsString(),
                payload.get("data").getAsString(), payload.get("tag").getAsString());
        assertNotNull(PermissionCache.parsePlayerData(plain).role());

        assertEquals(404, get(API + "uuid/00000000-1111-2222-3333-444444444444/roles", apiKey, publicKey).statusCode());
    }

    private static HttpResponse<String> get(String url, String apiKey, String publicKey) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(url))
                .header("X-API-Key", apiKey).header("X-Client-Public-Key", publicKey).build(), HttpResponse.BodyHandlers.ofString());
    }
}
