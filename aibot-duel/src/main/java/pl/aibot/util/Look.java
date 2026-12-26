package pl.aibot.util;

import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

/** Płynne obracanie kamery. */
public final class Look {
    private Look() {}

    public static float yawTo(Vec3d from, Vec3d to) {
        return (float) Math.toDegrees(Math.atan2(to.z - from.z, to.x - from.x)) - 90f;
    }

    /** Obraca w stronę punktu; zwraca pozostały błąd w stopniach. */
    public static float at(ClientPlayerEntity p, Vec3d target, float maxStep) {
        Vec3d eye = p.getEyePos();
        double dx = target.x - eye.x, dz = target.z - eye.z;
        float yaw = yawTo(eye, target);
        float pitch = (float) -Math.toDegrees(Math.atan2(target.y - eye.y, Math.sqrt(dx * dx + dz * dz)));
        float dYaw = MathHelper.wrapDegrees(yaw - p.getYaw());
        float dPitch = pitch - p.getPitch();
        p.setYaw(p.getYaw() + MathHelper.clamp(dYaw, -maxStep, maxStep));
        p.setPitch(MathHelper.clamp(p.getPitch() + MathHelper.clamp(dPitch, -maxStep, maxStep), -90f, 90f));
        return Math.max(Math.abs(dYaw) - maxStep, 0) + Math.max(Math.abs(dPitch) - maxStep, 0);
    }
}
