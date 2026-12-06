package dev.note8vr.math

/** Rigid transform: rotate, then translate. `a * b` applies b first, then a. */
data class Pose(val position: Vec3 = Vec3.ZERO, val rotation: Quat = Quat.IDENTITY) {

    operator fun times(o: Pose) = Pose(position + rotation.rotate(o.position), (rotation * o.rotation).normalized())

    fun transformPoint(p: Vec3) = position + rotation.rotate(p)
    fun transformVector(v: Vec3) = rotation.rotate(v)

    fun inverse(): Pose {
        val inv = rotation.conjugate()
        return Pose(inv.rotate(-position), inv)
    }

    val forward: Vec3 get() = rotation.forward
    val up: Vec3 get() = rotation.up
    val right: Vec3 get() = rotation.right

    fun withPosition(p: Vec3) = Pose(p, rotation)
    fun withRotation(r: Quat) = Pose(position, r)

    fun isFinite() = position.isFinite() && rotation.isFinite()

    companion object {
        val IDENTITY = Pose()

        fun lerp(a: Pose, b: Pose, t: Float) =
            Pose(Vec3.lerp(a.position, b.position, t), Quat.slerp(a.rotation, b.rotation, t))
    }
}
