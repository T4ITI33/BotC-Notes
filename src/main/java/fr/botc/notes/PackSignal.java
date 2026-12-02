package fr.botc.notes;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.client.MinecraftClient;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

/**
 * Pack de textures BotC installé avec le modpack : à la connexion à un serveur, si « botc-icones.zip »
 * est activé dans les packs de ressources, on envoie son empreinte SHA-1 au serveur (canal botc:pack_local).
 * Le proxy BotC ne propose alors pas son pack (pas de téléchargement ni de rechargement) si c'est la même
 * version. Rien n'est envoyé si le pack n'est pas activé ; un autre serveur ignore simplement le message.
 */
public final class PackSignal {
    public static final String PACK_FILE = "botc-icones.zip";

    public record Payload(String sha1) implements CustomPayload {
        public static final Id<Payload> ID = new Id<>(Identifier.of("botc", "pack_local"));
        // octets bruts (texte hexadécimal), sans préfixe de longueur : simple à lire côté proxy
        public static final PacketCodec<PacketByteBuf, Payload> CODEC = PacketCodec.of(
                (value, buf) -> buf.writeBytes(value.sha1().getBytes(StandardCharsets.UTF_8)),
                buf -> {
                    byte[] b = new byte[buf.readableBytes()];
                    buf.readBytes(b);
                    return new Payload(new String(b, StandardCharsets.UTF_8));
                });

        @Override
        public Id<? extends CustomPayload> getId() { return ID; }
    }

    private PackSignal() {}

    public static void register() {
        PayloadTypeRegistry.playC2S().register(Payload.ID, Payload.CODEC);
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            String sha1 = enabledPackSha1(client);
            if (sha1 == null) return;
            try {
                ClientPlayNetworking.send(new Payload(sha1));
            } catch (Exception e) {
                BotcNotes.LOGGER.debug("botc:pack_local non envoyé : {}", e.toString());
            }
        });
    }

    /** SHA-1 (hexadécimal) de resourcepacks/botc-icones.zip s'il est activé, sinon null. */
    private static String enabledPackSha1(MinecraftClient client) {
        if (!client.getResourcePackManager().getEnabledIds().contains("file/" + PACK_FILE)) return null;
        Path file = client.getResourcePackDir().resolve(PACK_FILE);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-1").digest(Files.readAllBytes(file));
            return HexFormat.of().formatHex(digest);
        } catch (Exception e) {
            BotcNotes.LOGGER.warn("Lecture de {} impossible : {}", file, e.toString());
            return null;
        }
    }
}
