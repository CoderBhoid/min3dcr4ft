package dev.mine3d.adapter;

import dev.mine3d.bridge.mcp.SseEventHub;
import dev.mine3d.bridge.runtime.AudioDirection;
import dev.mine3d.spatial.EphemeralEventBuffer;
import dev.mine3d.spatial.WorldEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEventListener;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.world.phys.Vec3;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

public final class Mine3DSoundListener implements SoundEventListener {
    private final AtomicBoolean worldReady;
    private final EphemeralEventBuffer eventBuffer;
    private final SseEventHub sseHub;
    private final Consumer<WorldEvent.AudioPing> pingListener;

    public Mine3DSoundListener(
        AtomicBoolean worldReady,
        EphemeralEventBuffer eventBuffer,
        SseEventHub sseHub
    ) {
        this(worldReady, eventBuffer, sseHub, null);
    }

    public Mine3DSoundListener(
        AtomicBoolean worldReady,
        EphemeralEventBuffer eventBuffer,
        SseEventHub sseHub,
        Consumer<WorldEvent.AudioPing> pingListener
    ) {
        this.worldReady = Objects.requireNonNull(worldReady, "worldReady");
        this.eventBuffer = Objects.requireNonNull(eventBuffer, "eventBuffer");
        this.sseHub = Objects.requireNonNull(sseHub, "sseHub");
        this.pingListener = pingListener;
    }

    @Override
    public void onPlaySound(SoundInstance sound, WeighedSoundEvents soundEvent, float range, boolean canHear) {
        if (!worldReady.get() || sound == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        if (player == null || level == null) {
            return;
        }
        Vec3 pos = player.position();
        boolean relative = sound.isRelative();
        double dx = sound.getX() - pos.x;
        double dy = sound.getY() - pos.y;
        double dz = sound.getZ() - pos.z;
        double distance = relative ? 0.0 : Math.sqrt(dx * dx + dy * dy + dz * dz);
        String direction = AudioDirection.classify(dx, dy, dz, player.getYRot(), relative);
        String soundId = sound.getIdentifier().toString();
        WorldEvent.AudioPing event = new WorldEvent.AudioPing(soundId, direction, distance, level.getGameTime());
        eventBuffer.push(event);
        sseHub.publish(event);
        if (pingListener != null) {
            pingListener.accept(event);
        }
    }
}
