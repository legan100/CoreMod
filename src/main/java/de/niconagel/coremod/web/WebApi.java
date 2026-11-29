package de.niconagel.coremod.web;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import de.niconagel.coremod.permission.BuildZones;
import de.niconagel.coremod.utils.DisconnectMessages;
import de.niconagel.coremod.utils.SetupManager;
import de.niconagel.coremod.utils.filemanager.FileManager;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.UserBanList;
import net.minecraft.server.players.UserBanListEntry;
import net.minecraft.server.players.UserWhiteList;
import net.minecraft.server.players.UserWhiteListEntry;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import org.slf4j.Logger;

import javax.annotation.Nullable;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * HTTP-API auf Port 8767 für Bauzonen, Bans und Whitelist. Jede Anfrage ist ein POST mit JSON-Body
 * und braucht den Header "X-API-Key" mit dem "server-apikey" aus CoreMod/api.yml.
 */
@EventBusSubscriber(value = Dist.DEDICATED_SERVER)
public final class WebApi {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int PORT = 8767;
    private static final int MAX_BODY = 1 << 20;
    /** Obergrenze je Anfrage für Rechtecke innerhalb einer Zone. */
    private static final int MAX_BOXES = 10_000;

    private static HttpServer http;

    private WebApi() {
    }

    private interface Action {
        String run(JsonObject body) throws Exception;
    }

    @SubscribeEvent
    public static void onStart(ServerStartedEvent event) {
        MinecraftServer server = event.getServer();
        String key = apiKey();

        try {
            http = HttpServer.create(new InetSocketAddress(PORT), 0);
        } catch (IOException e) {
            LOGGER.error("[CoreMod] API konnte Port {} nicht öffnen", PORT, e);
            return;
        }

        // GET /buildzone liefert alle Bauzonen (Format der buildzones.json), z.B. für die Karte im Web-Interface
        http.createContext("/buildzone", exchange -> handle(exchange, key, WebApi::buildZone, BuildZones::json));
        http.createContext("/ban", exchange -> handle(exchange, key, body -> onServer(server, () -> ban(server, body)), null));
        http.createContext("/whitelist", exchange -> handle(exchange, key, body -> onServer(server, () -> whitelist(server, body)), null));
        http.start();
        LOGGER.info("[CoreMod] API läuft auf Port {}", PORT);
    }

    @SubscribeEvent
    public static void onStop(ServerStoppingEvent event) {
        if (http != null) http.stop(0);
    }

    /** Fehlt der Schlüssel in der api.yml, wird einer erzeugt und eingetragen. */
    private static String apiKey() {
        FileManager config = SetupManager.getInstance().getRestFileManager();
        String key = config.getYamlValue("server-apikey");
        if (key == null) {
            byte[] random = new byte[32];
            new SecureRandom().nextBytes(random);
            key = HexFormat.of().formatHex(random);
            config.writeInNextFreeLine("server-apikey: " + key);
            LOGGER.info("[CoreMod] Neuer API-Schlüssel in CoreMod/api.yml (server-apikey) erzeugt");
        }
        return key;
    }

    /**
     * @param read Antwort auf GET (JSON, so wie sie ist), null = der Endpunkt kennt nur POST. GET braucht denselben
     *             Schlüssel wie POST.
     */
    private static void handle(HttpExchange exchange, String key, Action action, @Nullable Supplier<String> read) throws IOException {
        try (exchange) {
            // CORS für alle Endpunkte, damit Webseiten die API direkt aus dem Browser aufrufen können
            Headers headers = exchange.getResponseHeaders();
            headers.set("Access-Control-Allow-Origin", "*");
            headers.set("Access-Control-Allow-Methods", read == null ? "POST, OPTIONS" : "GET, POST, OPTIONS");
            headers.set("Access-Control-Allow-Headers", "Content-Type, X-API-Key");

            // Preflight des Browsers (OPTIONS, ohne Schlüssel) sofort bestätigen
            String method = exchange.getRequestMethod();
            if ("OPTIONS".equalsIgnoreCase(method)) {
                exchange.sendResponseHeaders(204, -1);
                return;
            }
            boolean get = read != null && "GET".equalsIgnoreCase(method);

            int status = 200;
            JsonObject response = new JsonObject();
            String header = exchange.getRequestHeaders().getFirst("X-API-Key");

            if (!exchange.getRequestURI().getPath().equals(exchange.getHttpContext().getPath())) {
                status = 404;
                response.addProperty("error", "Nicht gefunden");
            } else if (!get && !method.equals("POST")) {
                status = 405;
                response.addProperty("error", read == null ? "Nur POST erlaubt" : "Nur GET und POST erlaubt");
            } else if (header == null || key.isBlank() || key.equals("null")
                    || !MessageDigest.isEqual(key.getBytes(StandardCharsets.UTF_8), header.getBytes(StandardCharsets.UTF_8))) {
                status = 401;
                response.addProperty("error", "Ungültiger API-Schlüssel");
            } else if (get) {
                // Die Daten selbst, ohne success/message drumherum
                byte[] bytes = read.get().getBytes(StandardCharsets.UTF_8);
                headers.set("Content-Type", "application/json; charset=utf-8");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
                return;
            } else {
                try {
                    byte[] raw = exchange.getRequestBody().readNBytes(MAX_BODY + 1);
                    if (raw.length > MAX_BODY) throw new IllegalArgumentException("Anfrage zu groß");
                    response.addProperty("message", action.run(JsonParser.parseString(new String(raw, StandardCharsets.UTF_8)).getAsJsonObject()));
                } catch (RuntimeException e) {
                    // Fehlende oder falsche Felder im JSON
                    status = 400;
                    response.addProperty("error", e.getMessage() == null ? "Ungültige Anfrage" : e.getMessage());
                } catch (Exception e) {
                    LOGGER.error("[CoreMod] API-Fehler bei {}", exchange.getRequestURI(), e);
                    status = 500;
                    response.addProperty("error", "Interner Fehler");
                }
            }

            response.addProperty("success", status == 200);
            byte[] bytes = response.toString().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }

    /** Ban- und Whitelist-Listen und Spieler gehören dem Server-Thread. */
    private static String onServer(MinecraftServer server, Supplier<String> task) throws Exception {
        try {
            return server.submit(task).get(10, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            throw e.getCause() instanceof Exception cause ? cause : e;
        }
    }

    // ---------------------------------------------------------------- Bauzonen

    /**
     * Verwaltet benannte Bauzonen aus Block-Rechtecken ("from" → "to" in X/Z-Block-Koordinaten).
     * Aktionen: "create", "rename", "add_boxes", "cut_boxes", "add_players", "remove_players", "update", "delete".
     */
    private static String buildZone(JsonObject body) throws IOException {
        return switch (required(body, "action")) {
            case "create" -> {
                ResourceLocation dimension = ResourceLocation.tryParse(
                        body.has("dimension") && !body.get("dimension").isJsonNull()
                                ? body.get("dimension").getAsString()
                                : "minecraft:overworld");
                if (dimension == null) throw new IllegalArgumentException("Ungültige Dimension");

                String name = body.has("name") && !body.get("name").isJsonNull() ? body.get("name").getAsString() : "";
                List<UUID> players = parsePlayers(body, false);
                List<BuildZones.Box> boxes = parseBoxes(body, true);

                BuildZones.Zone created = BuildZones.create(name, dimension.toString(), players, boxes);
                yield "Bauzone \"" + created.name() + "\" erstellt (" + created.boxes().size() + " Rechteck(e))";
            }
            case "rename" -> {
                BuildZones.Zone renamed = BuildZones.rename(required(body, "id"), required(body, "name"));
                yield "Bauzone umbenannt in \"" + renamed.name() + "\"";
            }
            case "add_boxes" -> {
                BuildZones.Zone updated = BuildZones.addBoxes(required(body, "id"), parseBoxes(body, true));
                yield "Bauzone \"" + updated.name() + "\" erweitert (" + updated.boxes().size() + " Rechteck(e))";
            }
            case "cut_boxes" -> {
                BuildZones.Zone updated = BuildZones.cutBoxes(required(body, "id"), parseBoxes(body, true));
                yield updated == null
                        ? "Bauzone vollständig abgetrennt und gelöscht"
                        : "Bereich aus \"" + updated.name() + "\" abgetrennt (" + updated.boxes().size() + " Rechteck(e))";
            }
            case "add_players" -> {
                BuildZones.Zone updated = BuildZones.addPlayers(required(body, "id"), parsePlayers(body, true));
                yield "Spieler zu \"" + updated.name() + "\" hinzugefügt";
            }
            case "remove_players" -> {
                BuildZones.Zone updated = BuildZones.removePlayers(required(body, "id"), parsePlayers(body, true));
                yield "Spieler aus \"" + updated.name() + "\" entfernt";
            }
            case "update" -> {
                String id = required(body, "id");
                String name = body.has("name") && !body.get("name").isJsonNull() ? body.get("name").getAsString() : null;
                List<UUID> players = body.has("players") && !body.get("players").isJsonNull() ? parsePlayers(body, false) : null;
                List<BuildZones.Box> boxes = (body.has("boxes") || body.has("from") || body.has("to"))
                        ? parseBoxes(body, true) : null;
                BuildZones.Zone updated = BuildZones.update(id, name, players, boxes);
                yield "Bauzone \"" + updated.name() + "\" aktualisiert";
            }
            case "delete" -> {
                BuildZones.delete(required(body, "id"));
                yield "Bauzone gelöscht";
            }
            default -> throw new IllegalArgumentException(
                    "\"action\" muss create, rename, add_boxes, cut_boxes, add_players, remove_players, update oder delete sein");
        };
    }

    private static List<UUID> parsePlayers(JsonObject body, boolean requiredNonEmpty) {
        List<UUID> players = new ArrayList<>();
        if (body.has("players") && !body.get("players").isJsonNull()) {
            for (JsonElement player : body.getAsJsonArray("players")) {
                players.add(UUID.fromString(player.getAsString()));
            }
        }
        if (requiredNonEmpty && players.isEmpty()) {
            throw new IllegalArgumentException("Keine Spieler angegeben");
        }
        return players;
    }

    private static List<BuildZones.Box> parseBoxes(JsonObject body, boolean requiredNonEmpty) {
        List<BuildZones.Box> boxes = new ArrayList<>();
        if (body.has("boxes") && !body.get("boxes").isJsonNull()) {
            for (JsonElement element : body.getAsJsonArray("boxes")) {
                boxes.add(parseBox(element.getAsJsonObject()));
            }
        }
        if (body.has("from") || body.has("to")) {
            boxes.add(parseFromTo(body));
        }
        if (requiredNonEmpty && boxes.isEmpty()) {
            throw new IllegalArgumentException("Keine Bereiche angegeben (\"boxes\" oder \"from\"/\"to\")");
        }
        if (boxes.size() > MAX_BOXES) {
            throw new IllegalArgumentException("Mehr als " + MAX_BOXES + " Rechtecke");
        }
        return boxes;
    }

    private static BuildZones.Box parseBox(JsonObject obj) {
        if (obj.has("from") || obj.has("to")) {
            return parseFromTo(obj);
        }
        if (obj.has("minX") && obj.has("minZ") && obj.has("maxX") && obj.has("maxZ")) {
            return BuildZones.Box.of(
                    obj.get("minX").getAsInt(), obj.get("minZ").getAsInt(),
                    obj.get("maxX").getAsInt(), obj.get("maxZ").getAsInt());
        }
        throw new IllegalArgumentException("Rechteck braucht \"from\"/\"to\" oder \"minX\"/\"minZ\"/\"maxX\"/\"maxZ\"");
    }

    private static BuildZones.Box parseFromTo(JsonObject obj) {
        JsonObject from = obj.getAsJsonObject("from");
        JsonObject to = obj.getAsJsonObject("to");
        if (from == null || to == null) {
            throw new IllegalArgumentException("Bereich braucht \"from\" und \"to\"");
        }
        return BuildZones.Box.of(
                from.get("x").getAsInt(), from.get("z").getAsInt(),
                to.get("x").getAsInt(), to.get("z").getAsInt());
    }

    // ---------------------------------------------------------------- Ban & Whitelist

    /** {"uuid": "…", "action": "ban" | "unban", "reason": "…", "expires": "2026-12-31T23:59:00Z"}. Ohne "expires" permanent. */
    private static String ban(MinecraftServer server, JsonObject body) {
        GameProfile profile = profile(server, body);
        UserBanList bans = server.getPlayerList().getBans();

        switch (required(body, "action")) {
            case "ban" -> {
                String reason = body.has("reason") ? body.get("reason").getAsString() : "Kein Grund angegeben";
                Date expires = body.has("expires") && !body.get("expires").isJsonNull()
                        ? Date.from(Instant.parse(body.get("expires").getAsString())) : null;

                bans.add(new UserBanListEntry(profile, null, "CoreMod-API", expires, reason));
                ServerPlayer online = server.getPlayerList().getPlayer(profile.getId());
                if (online != null) online.connection.disconnect(DisconnectMessages.banScreen(reason, expires));
                return profile.getName() + " wurde gebannt";
            }
            case "unban" -> {
                if (!bans.isBanned(profile)) return profile.getName() + " war nicht gebannt";
                bans.remove(profile);
                return profile.getName() + " wurde entbannt";
            }
            default -> throw new IllegalArgumentException("\"action\" muss \"ban\" oder \"unban\" sein");
        }
    }

    /** {"uuid": "…", "action": "add" | "remove"}. */
    private static String whitelist(MinecraftServer server, JsonObject body) {
        GameProfile profile = profile(server, body);
        UserWhiteList whitelist = server.getPlayerList().getWhiteList();

        switch (required(body, "action")) {
            case "add" -> {
                whitelist.add(new UserWhiteListEntry(profile));
                return profile.getName() + " steht auf der Whitelist";
            }
            case "remove" -> {
                whitelist.remove(profile);
                // Wie Vanillas /whitelist remove: bei enforce-whitelist fliegt der Spieler sofort
                if (server.getPlayerList().isUsingWhitelist()) server.kickUnlistedPlayers(server.createCommandSourceStack());
                return profile.getName() + " steht nicht mehr auf der Whitelist";
            }
            default -> throw new IllegalArgumentException("\"action\" muss \"add\" oder \"remove\" sein");
        }
    }

    /** Name aus dem Cache des Servers, sonst aus "name" im Body, sonst die UUID. Bans und Whitelist prüfen nur die UUID. */
    private static GameProfile profile(MinecraftServer server, JsonObject body) {
        UUID uuid = UUID.fromString(required(body, "uuid"));
        String name = body.has("name") ? body.get("name").getAsString() : uuid.toString();
        return server.getProfileCache().get(uuid).orElseGet(() -> new GameProfile(uuid, name));
    }

    private static String required(JsonObject body, String field) {
        JsonElement value = body.get(field);
        if (value == null || value.isJsonNull()) throw new IllegalArgumentException("\"" + field + "\" fehlt");
        return value.getAsString();
    }
}
