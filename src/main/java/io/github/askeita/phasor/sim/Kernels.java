package io.github.askeita.phasor.sim;

/** Chooses the FDTD kernel. SIMD is opt-in (PHASOR_SIMD=1 or -Dphasor.simd=true) and needs --add-modules jdk.incubator.vector. */
final class Kernels {

    private static final FdtdKernel SIMD = loadSimd();

    private Kernels() {
    }

    static boolean simdRequested() {
        String env = System.getenv("PHASOR_SIMD");
        return "1".equals(env) || "true".equalsIgnoreCase(env) || Boolean.getBoolean("phasor.simd");
    }

    static boolean simdAvailable() {
        return SIMD != null;
    }

    static FdtdKernel scalar() {
        return ScalarKernel.INSTANCE;
    }

    static FdtdKernel simd() {
        return SIMD;
    }

    /** The kernel used by default: SIMD only if requested and loadable. */
    static FdtdKernel defaultKernel() {
        return simdRequested() && SIMD != null ? SIMD : ScalarKernel.INSTANCE;
    }

    private static FdtdKernel loadSimd() {
        try {
            return (FdtdKernel) Class.forName("io.github.askeita.phasor.sim.SimdKernel")
                    .getDeclaredConstructor().newInstance();
        } catch (Throwable t) {
            return null;
        }
    }
}
