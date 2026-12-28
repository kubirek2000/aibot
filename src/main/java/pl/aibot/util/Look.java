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

    private static float lastYawStep, lastPitchStep;
    private static int lastAge;

    /**
     * Obraca w stronę punktu jak myszką: rusza łagodnie, przyspiesza i hamuje przy celu.
     * maxStep >= 90 to akcja ratunkowa (woda, blok): obrót natychmiastowy.
     * Zwraca pozostały błąd w stopniach.
     */
    public static float at(ClientPlayerEntity p, Vec3d target, float maxStep) {
        Vec3d eye = p.getEyePos();
        double dx = target.x - eye.x, dz = target.z - eye.z;
        float yaw = yawTo(eye, target);
        float pitch = (float) -Math.toDegrees(Math.atan2(target.y - eye.y, Math.sqrt(dx * dx + dz * dz)));
        float dYaw = MathHelper.wrapDegrees(yaw - p.getYaw());
        float dPitch = pitch - p.getPitch();
        if (p.age - lastAge > 1 || p.age < lastAge) lastYawStep = lastPitchStep = 0;
        lastAge = p.age;
        float stepYaw = step(dYaw, lastYawStep, maxStep);
        float stepPitch = step(dPitch, lastPitchStep, maxStep);
        lastYawStep = Math.abs(stepYaw);
        lastPitchStep = Math.abs(stepPitch);
        p.setYaw(p.getYaw() + stepYaw);
        p.setPitch(MathHelper.clamp(p.getPitch() + stepPitch, -90f, 90f));
        return Math.abs(dYaw - stepYaw) + Math.abs(dPitch - stepPitch);
    }

    private static float step(float delta, float last, float maxStep) {
        if (maxStep >= 90f) return MathHelper.clamp(delta, -maxStep, maxStep);
        float size = Math.abs(delta);
        if (size < 1f) return 0; // bez drgań o ułamki stopnia
        float speed = Math.min(Math.max(size * 0.45f, 2f), Math.min(maxStep, last + 9f));
        return Math.signum(delta) * Math.min(speed, size);
    }
}
