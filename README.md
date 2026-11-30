# Phasor

A stateful [MCP](https://modelcontextprotocol.io) server that gives an LLM a deterministic **2D wave-physics sandbox**
based on the finite-difference time-domain (FDTD) method. An LLM cannot integrate a PDE in its head; with Phasor it can
build a scene, run it, and read back images and numbers like an engineer would.

**Status:** Phase 1 (2D acoustics, stdio transport). 2D TM<sub>z</sub> electromagnetics, CPML boundaries, Streamable
HTTP and performance work are planned (Phases 2 and 3). 3D is out of scope.

## What it simulates

2D linear acoustics (pressure and particle velocity on a staggered Yee grid, second order in space and time):
room modes and standing waves, baffles and sound shadows, diffraction around obstacles, reflection and absorption by
materials, phased-array beam steering.

* Grid spacing and time step are chosen automatically from `f_max` and the fastest sound speed (CFL-stable).
* Boundaries per wall: `rigid`, `pressure_release`, or `absorbing` (graded damping layer added outside the domain,
  about -78 dB residual).
* Materials are defined by density and sound speed (impedance) plus an optional matched damping.
* Soft sources: point, line, phased array; sine, Ricker and Gaussian wavelets.

## Tools

| Tool | Purpose |
| --- | --- |
| `create_simulation` | Domain size, `f_max`, medium, boundaries; returns `simulation_id`, grid and stability info |
| `add_geometry` | Rectangle / circle / polygon with a material preset or custom `rho`, `c`, damping |
| `add_source` | Point, line or phased-array source with sine / Ricker / Gaussian wavelet |
| `add_probe` | Virtual microphone recording p(t) |
| `run_simulation` | Advance by `duration_s` or `steps`; optional RMS / intensity accumulation; wall-clock budget |
| `inspect_field` | PNG heat map (pressure, velocity, rms, rms_db, intensity, material) **plus** JSON stats and probe spectra |
| `get_probe_data` | Decimated time series and FFT peaks / spectrum per probe |
| `get_simulation`, `list_simulations`, `list_materials` | Introspection |
| `remove_object`, `reset_simulation`, `delete_simulation` | Iterate and clean up |

Conventions: SI units, x to the right, y up, origin at the lower-left corner. Amplitudes are in arbitrary linear
pressure units (the model is linear, so only ratios and dB differences are meaningful).

### Typical workflow

1. `create_simulation` (e.g. 6 m x 4 m, `f_max_hz` 600, `boundary` `absorbing`)
2. `add_geometry` (a concrete baffle), `add_source` (a 400 Hz sine), `add_probe`
3. `run_simulation` for ~50 ms so waves reach steady state, then again with `reset_accumulators=true`
4. `inspect_field` with `field=rms_db` to see the shadow zone; `get_probe_data` for numbers

For room modes use a Ricker pulse in a `rigid` room and read the probe spectrum peaks.

## Build and run

Requires JDK 21 and Maven.

```bash
mvn package            # runs the tests and builds target/phasor-0.1.0-SNAPSHOT-all.jar
java -jar target/phasor-0.1.0-SNAPSHOT-all.jar   # speaks MCP on stdin/stdout, logs to stderr
```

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

## Validation

`mvn test` includes physics checks against analytic results: arrival time r/c, 1/sqrt(r) cylindrical spreading,
energy conservation in a closed rigid box, CFL stability threshold, rectangular-room modes (within 1.5 %),
absorbing-layer residual, impedance-step reflection coefficient, and wall reflection signs. An MCP integration test
drives the real server over stdio.

## Limitations

* 2D only; no 3D or out-of-plane propagation. Cylindrical (1/sqrt(r)) spreading differs from real 3D sound.
* Geometry is staircased to the grid (error about one cell); thin features narrower than a cell are widened.
* Linear, lossless-by-default air; no flow, no frequency-dependent absorption.
* Numerical dispersion grows with distance; the default 20 points per wavelength keeps it small for rooms.

## License

See [LICENSE](LICENSE).
