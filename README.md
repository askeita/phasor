# Phasor

A stateful [MCP](https://modelcontextprotocol.io) server that gives an LLM a deterministic **2D wave-physics sandbox**
based on the finite-difference time-domain (FDTD) method. An LLM cannot integrate a PDE in its head; with Phasor it can
build a scene, run it, and read back images and numbers like an engineer would.

**Status:** Phases 1 and 2 (2D acoustics and 2D TM<sub>z</sub> electromagnetics; stdio and Streamable HTTP
transports). Performance work is planned (Phase 3). 3D is out of scope.

## What it simulates

Two modes, selected with `mode` in `create_simulation`, both on a staggered Yee grid (second order in space and time):

* **`acoustic`** (default): linear acoustics, i.e. pressure and particle velocity. Room modes and standing waves,
  baffles and sound shadows, diffraction, reflection and absorption by materials, phased-array beam steering.
* **`em`**: 2D TM<sub>z</sub> Maxwell equations (Ez, Hx, Hy in SI units). Dielectrics (lenses, slabs), conductors
  and PEC/PMC walls, lossy media, slit and aperture diffraction, Wi-Fi style room coverage, antenna arrays and
  waveguide-like structures. Internally the EM mode reuses the acoustic solver through the exact analogy
  p = Ez, v = (-Hy, Hx), rho = mu, 1/kappa = epsilon (so rho*c is the wave impedance, and conductivity is an
  electric-only loss).

* Grid spacing and time step are chosen automatically from `f_max` and the fastest wave speed (CFL-stable). For `em`,
  tell the grid the largest refractive index you will use with `max_refractive_index`.
* Boundaries per wall: acoustic `rigid` / `pressure_release`, EM `pmc` / `pec` (the same two conditions), or
  `absorbing` (graded matched-damping layer added outside the domain, about -78 dB residual; used instead of CPML,
  which would not have improved on the target).
* Materials are defined by density and sound speed (acoustic) or `epsilon_r`, `mu_r`, `sigma` (EM), plus an optional
  matched damping.
* Soft sources: point, line, phased array; sine, Ricker and Gaussian wavelets.

## Tools

| Tool | Purpose |
| --- | --- |
| `create_simulation` | Mode, domain size, `f_max`, medium, boundaries; returns `simulation_id`, grid and stability info |
| `add_geometry` | Rectangle / circle / polygon / convex lens with a material preset or custom properties |
| `add_source` | Point, line or phased-array source with sine / Ricker / Gaussian wavelet |
| `add_probe` | Virtual sensor recording the primary field (p or Ez) over time |
| `run_simulation` | Advance by `duration_s` or `steps`; optional RMS / flux accumulation; wall-clock budget |
| `inspect_field` | PNG heat map (pressure/ez, velocity/h, rms, rms_db, intensity/poynting, material) **plus** JSON stats and probe spectra |
| `get_probe_data` | Decimated time series and FFT peaks / spectrum per probe |
| `get_simulation`, `list_simulations`, `list_materials` | Introspection (`list_materials` takes `mode`) |
| `remove_object`, `reset_simulation`, `delete_simulation` | Iterate and clean up |

Conventions: SI units, x to the right, y up, origin at the lower-left corner. The model is linear, so source
amplitudes only scale the result (EM fields are V/m for a unit-amplitude soft source; acoustic amplitudes are in
arbitrary pressure units).

### Typical workflow

1. `create_simulation` (e.g. 6 m x 4 m, `f_max_hz` 600, `boundary` `absorbing`)
2. `add_geometry` (a concrete baffle), `add_source` (a 400 Hz sine), `add_probe`
3. `run_simulation` for ~50 ms so waves reach steady state, then again with `reset_accumulators=true`
4. `inspect_field` with `field=rms_db` to see the shadow zone; `get_probe_data` for numbers

For room modes use a Ricker pulse in a `rigid` room and read the probe spectrum peaks.

EM example: `create_simulation` (`mode=em`, 1 m x 0.8 m, `f_max_hz` 4e9, `max_refractive_index` 2), `add_geometry`
(`shape=lens`, `aperture` 0.4, `thickness` 0.1, `refractive_index` 2; the reply includes the thin-lens focal
length), a `line` source at 3 GHz as a plane-wave emitter, run, then `inspect_field` with `field=rms`.

## Build and run

Requires JDK 21 and Maven.

```bash
mvn package            # runs the tests and builds target/phasor-0.1.0-SNAPSHOT-all.jar
java -jar target/phasor-0.1.0-SNAPSHOT-all.jar   # speaks MCP on stdin/stdout, logs to stderr
```

### Streamable HTTP (remote hosting)

```bash
java -jar target/phasor-0.1.0-SNAPSHOT-all.jar --http 8080      # http://127.0.0.1:8080/mcp
java -jar target/phasor-0.1.0-SNAPSHOT-all.jar --http 8080 --host 0.0.0.0
```

`PHASOR_HTTP_PORT` / `PHASOR_HTTP_HOST` are equivalent to the flags (setting the port variable alone selects HTTP).
The default bind address is loopback. **There is no authentication**: when binding another address, put the server
behind a reverse proxy that authenticates and terminates TLS. Point a client at `http://host:8080/mcp`
(VS Code: `{"type": "http", "url": "http://127.0.0.1:8080/mcp"}`).

### MCP client configuration

Claude Desktop (`claude_desktop_config.json`) or any client using the `mcpServers` format:

```json
{
  "mcpServers": {
    "phasor": {
      "command": "java",
      "args": ["-jar", "/absolute/path/to/phasor/target/phasor-0.1.0-SNAPSHOT-all.jar"]
    }
  }
}
```

VS Code / GitHub Copilot (`.vscode/mcp.json`):

```json
{
  "servers": {
    "phasor": {
      "type": "stdio",
      "command": "java",
      "args": ["-jar", "/absolute/path/to/phasor/target/phasor-0.1.0-SNAPSHOT-all.jar"]
    }
  }
}
```

### Limits (environment variables)

| Variable | Default | Meaning |
| --- | --- | --- |
| `PHASOR_MAX_CELLS` | 4194304 | Largest grid (cells, including absorber) |
| `PHASOR_MAX_SESSIONS` | 8 | Concurrent simulations |
| `PHASOR_SESSION_TTL_MINUTES` | 30 | Idle simulations are evicted after this time |
| `PHASOR_MEMORY_BUDGET_MB` | min(1024, heap/2) | Total simulation memory (about 48 bytes per cell) |
| `PHASOR_THREADS` | min(cores, 8) | Worker threads per FDTD step (1 = serial); grids under 150,000 cells always run serially |
| `PHASOR_SIMD` | off | `1` selects the Vector API kernel (needs `--add-modules jdk.incubator.vector`, see below) |

## Performance

The step loops are split into row chunks over a shared `ForkJoinPool` (velocity phase, wall update, pressure phase,
with a join between phases). Results are bit-identical to the serial run, which `ParallelKernelTest` checks.

An optional SIMD kernel uses the incubating Vector API (no fused multiply-add, so it is also bit-identical).
It is opt-in because the module must be enabled on the command line; without it Phasor silently uses the scalar kernel:

```
PHASOR_SIMD=1 java --add-modules jdk.incubator.vector -jar target/phasor-0.1.0-SNAPSHOT-all.jar
```

JMH benchmark (kept out of the server jar): `mvn -P bench package && java -jar target/benchmarks.jar`.
Measured on a busy 4-thread laptop (2 physical cores), 4 x 3 m domain, ~650k cells, time per step:

| Kernel | 1 thread | 2 threads | 4 threads |
| --- | --- | --- | --- |
| scalar | 6.8 ms (~96 M cell-updates/s) | 4.1 ms | 5.2 ms |
| SIMD (128-bit) | 3.4 ms | 3.6 ms | 3.5 ms |

The step is memory-bandwidth bound (nine float arrays), so SIMD gives about 2x and threads add little on top on
this machine; expect better thread scaling on hardware with more memory channels. Numbers are noisy; re-measure locally.

## Validation

`mvn test` includes physics checks against analytic results: arrival time r/c, 1/sqrt(r) cylindrical spreading,
energy conservation in a closed rigid box, CFL stability threshold, rectangular-room modes (within 1.5 %),
absorbing-layer residual, impedance-step reflection coefficient, and wall reflection signs. EM mode adds speed of
light arrival time, the Fresnel coefficient of a glass interface (-0.2), PEC/PMC reflection signs, lossy-medium
attenuation exp(-alpha L), PEC blocking, and the focal position of a convex lens. An MCP integration test drives the
real server over stdio.

## Limitations

* 2D only; no 3D or out-of-plane propagation. Cylindrical (1/sqrt(r)) spreading differs from real 3D sound.
* Geometry is staircased to the grid (error about one cell); thin features narrower than a cell are widened.
* Linear, lossless-by-default media; no flow, no frequency-dependent absorption or dispersion (EM materials are
  frequency-independent; metals are modelled as high-conductivity or PEC, without skin-effect subgrid modelling).
* Numerical dispersion grows with distance; the default 20 points per wavelength keeps it small for rooms.

## License

See [LICENSE](LICENSE).
