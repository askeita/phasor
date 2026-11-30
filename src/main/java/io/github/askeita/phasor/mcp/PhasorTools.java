package io.github.askeita.phasor.mcp;

import io.github.askeita.phasor.session.Session;
import io.github.askeita.phasor.session.SessionManager;
import io.github.askeita.phasor.sim.GridSpec;
import io.github.askeita.phasor.sim.PhasorException;
import io.github.askeita.phasor.sim.Simulation;
import io.github.askeita.phasor.sim.bc.WallType;
import io.github.askeita.phasor.sim.bc.Walls;
import io.github.askeita.phasor.sim.geom.Material;
import io.github.askeita.phasor.sim.geom.MaterialLibrary;
import io.github.askeita.phasor.sim.geom.Shape;
import io.github.askeita.phasor.sim.probe.Probe;
import io.github.askeita.phasor.sim.src.Source;
import io.github.askeita.phasor.sim.src.Wavelet;
import io.modelcontextprotocol.spec.McpSchema;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static io.github.askeita.phasor.mcp.ProbeAnalysis.r;

/** The MCP tool surface: one method per tool, all delegating to the session-managed simulations. */
final class PhasorTools {

    static final long MAX_STEPS_PER_CALL = 1_000_000;
    static final double DEFAULT_WALL_BUDGET_S = 25;
    static final double MAX_WALL_BUDGET_S = 120;

    private final SessionManager sessions;

    PhasorTools(SessionManager sessions) {
        this.sessions = sessions;
    }

    List<ToolDef> all() {
        List<ToolDef> tools = new ArrayList<>();
        tools.add(createSimulation());
        tools.add(addGeometry());
        tools.add(addSource());
        tools.add(addProbe());
        tools.add(runSimulation());
        tools.add(inspectField());
        tools.add(getProbeData());
        tools.add(getSimulation());
        tools.add(removeObject());
        tools.add(resetSimulation());
        tools.add(deleteSimulation());
        tools.add(listSimulations());
        tools.add(listMaterials());
        return tools;
    }

    // ------------------------------------------------------------------ create_simulation

    private ToolDef createSimulation() {
        Map<String, Object> schema = Schema.object()
                .number("domain_width_m", "Domain size along x in metres.", true)
                .number("domain_height_m", "Domain size along y in metres.", true)
                .number("f_max_hz", "Highest frequency of interest in Hz. Sets the grid spacing "
                        + "(dx = c / (f_max * points_per_wavelength)); cost grows with f_max^3.", true)
                .string("mode", "Physics mode. Only 'acoustic' (2D pressure waves) is available.", false, "acoustic")
                .number("points_per_wavelength", "Grid points per wavelength at f_max (6-60, default 20).", false)
                .string("medium", "Background medium preset (see list_materials). Default 'air'.", false)
                .number("medium_density_kg_m3", "Custom background density; use together with medium_speed_m_s.", false)
                .number("medium_speed_m_s", "Custom background sound speed; use together with medium_density_kg_m3.",
                        false)
                .string("boundary", "Boundary type for all four walls: 'rigid' (sound-hard mirror), "
                        + "'pressure_release' (sound-soft, inverts reflections) or 'absorbing' (open space, graded "
                        + "damping layer added outside the domain). Default 'absorbing'.", false,
                        "rigid", "pressure_release", "absorbing")
                .object("boundaries", "Per-wall override, e.g. {\"left\":\"rigid\",\"top\":\"absorbing\"}. Keys: left, "
                        + "right, bottom, top. Walls not listed use 'boundary'.")
                .number("max_speed_m_s", "Largest sound speed you will use in any material. It sets the time step "
                        + "(CFL). Materials faster than this are clamped with impedance preserved. Default 1.5 x "
                        + "medium speed.", false)
                .number("min_speed_m_s", "Slowest sound speed you will use (default: medium speed). Lower values "
                        + "give a finer grid.", false)
                .number("cfl", "Courant number in (0, 1]; time step = cfl * dx / (c_max * sqrt(2)). Default 0.9.",
                        false)
                .integer("absorber_cells", "Thickness of the absorbing layer in cells (8-100, default 20).", false)
                .build();
        return new ToolDef("create_simulation",
                "Create a 2D acoustic FDTD simulation (x to the right, y up, origin at the lower-left corner, SI "
                        + "units). Automatically picks a stable grid spacing and time step. Returns the "
                        + "simulation_id used by all other tools. Typical workflow: create_simulation -> add_geometry "
                        + "-> add_source -> add_probe -> run_simulation -> inspect_field.",
                schema, ToolResults.guarded("create_simulation", this::doCreate));
    }

    private McpSchema.CallToolResult doCreate(Args a) {
        String mode = a.str("mode", "acoustic");
        if (!mode.equalsIgnoreCase("acoustic")) {
            throw new PhasorException("mode '" + mode + "' is not available; only 'acoustic' is implemented");
        }
        Material medium = parseMedium(a);
        WallType base = WallType.parse(a.str("boundary", "absorbing"));
        Map<String, Object> per = a.obj("boundaries");
        Walls walls = new Walls(wall(per, "left", base), wall(per, "right", base), wall(per, "bottom", base),
                wall(per, "top", base));
        Simulation.Params params = new Simulation.Params(a.requireNum("domain_width_m"),
                a.requireNum("domain_height_m"), a.requireNum("f_max_hz"), a.num("points_per_wavelength", 20), medium,
                walls, a.num("max_speed_m_s", 1.5 * medium.c()), a.num("min_speed_m_s", medium.c()),
                a.num("cfl", 0.9), a.integer("absorber_cells", 20), 0);
        Simulation sim = sessions.create(params);
        GridSpec g = sim.grid();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("simulation_id", sim.id());
        out.put("mode", "acoustic");
        out.put("domain_m", Map.of("width", r(g.lengthX()), "height", r(g.lengthY())));
        Map<String, Object> grid = new LinkedHashMap<>();
        grid.put("nx", g.nx());
        grid.put("ny", g.ny());
        grid.put("dx_m", r(g.dx()));
        grid.put("physical_cells", g.physicalCells());
        grid.put("total_cells_incl_absorber", g.totalCells());
        out.put("grid", grid);
        out.put("time_step_s", r(g.dt()));
        out.put("steps_per_second_of_sim_time", r(1 / g.dt()));
        out.put("courant_number", r(params.cfl()));
        out.put("medium", describe(medium));
        out.put("boundaries", Map.of("left", sim.params().walls().left().id(), "right",
                sim.params().walls().right().id(), "bottom", sim.params().walls().bottom().id(), "top",
                sim.params().walls().top().id()));
        out.put("speed_limits_m_s", Map.of("min", r(params.minSpeed()), "max", r(params.maxSpeed())));
        out.put("memory_mb", Math.round(sim.memoryBytes() / 1048576.0 * 10) / 10.0);
        out.put("note", "Domain width/height were rounded up to whole cells. Coordinates for all tools are in metres "
                + "within [0, width] x [0, height]. Amplitudes are in arbitrary linear pressure units.");
        return ToolResults.json(out);
    }

    private static WallType wall(Map<String, Object> per, String key, WallType fallback) {
        return per != null && per.get(key) != null ? WallType.parse(per.get(key).toString()) : fallback;
    }

    private static Material parseMedium(Args a) {
        if (a.has("medium_density_kg_m3") || a.has("medium_speed_m_s")) {
            return new Material("custom", a.requireNum("medium_density_kg_m3"), a.requireNum("medium_speed_m_s"), 0);
        }
        return preset(a.str("medium", "air"));
    }

    private static Material preset(String name) {
        return MaterialLibrary.find(name).orElseThrow(() -> new PhasorException("unknown material '" + name
                + "'. Available presets: " + MaterialLibrary.all().keySet()
                + " (or give explicit rho and c)"));
    }

    private static Map<String, Object> describe(Material m) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", m.name());
        out.put("density_kg_m3", r(m.rho()));
        out.put("speed_m_s", r(m.c()));
        out.put("impedance_rayl", r(m.impedance()));
        out.put("damping_per_s", r(m.damping()));
        return out;
    }

    // ------------------------------------------------------------------ add_geometry

    private ToolDef addGeometry() {
        Map<String, Object> schema = Schema.object()
                .string("simulation_id", "Simulation id.", true)
                .string("shape", "Obstacle shape. rect: x, y (lower-left corner), width, height. circle: x, y (centre), "
                        + "radius. polygon: points [[x,y],...].", true, "rect", "circle", "polygon")
                .number("x", "rect lower-left x, or circle centre x [m].", false)
                .number("y", "rect lower-left y, or circle centre y [m].", false)
                .number("width", "rect width [m].", false)
                .number("height", "rect height [m].", false)
                .number("radius", "circle radius [m].", false)
                .points("points", "polygon vertices [[x,y],...] in metres.", false)
                .string("material", "Material preset: air, helium, water, wood, glass, concrete, steel, rigid, "
                        + "foam_absorber (see list_materials). Reflection follows from impedance rho*c.", false)
                .number("rho", "Custom density [kg/m^3] (use with c instead of material).", false)
                .number("c", "Custom sound speed [m/s].", false)
                .number("damping_per_s", "Matched damping rate [1/s] (impedance-neutral absorption); amplitude decays "
                        + "as exp(-damping*distance/c).", false)
                .build();
        return new ToolDef("add_geometry",
                "Add an obstacle or region with different acoustic material (wall, baffle, absorber panel, water "
                        + "pocket...). Later shapes overwrite earlier ones where they overlap. Shapes are rasterised to "
                        + "grid cells (accuracy about one cell); a thickness below one cell is widened to one cell.",
                schema, ToolResults.guarded("add_geometry", this::doAddGeometry));
    }

    private McpSchema.CallToolResult doAddGeometry(Args a) {
        Shape shape = switch (a.requireStr("shape").toLowerCase()) {
            case "rect", "rectangle", "box" ->
                    new Shape.Rect(a.requireNum("x"), a.requireNum("y"), a.requireNum("width"), a.requireNum("height"));
            case "circle" -> new Shape.Circle(a.requireNum("x"), a.requireNum("y"), a.requireNum("radius"));
            case "polygon" -> new Shape.Polygon(a.points("points"));
            default -> throw new PhasorException("shape must be rect, circle or polygon");
        };
        Material material;
        if (a.has("rho") || a.has("c")) {
            material = new Material("custom", a.requireNum("rho"), a.requireNum("c"), a.num("damping_per_s", 0));
        } else if (a.has("material")) {
            Material base = preset(a.requireStr("material"));
            material = a.has("damping_per_s")
                    ? new Material(base.name(), base.rho(), base.c(), a.num("damping_per_s", 0)) : base;
        } else {
            throw new PhasorException("specify 'material' (preset) or both 'rho' and 'c'. Presets: "
                    + MaterialLibrary.all().keySet());
        }
        return sessions.withSimulation(a.requireStr("simulation_id"), sim -> {
            Simulation.GeometryEntry g = sim.addGeometry(shape, material);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("geometry_id", g.id());
            out.put("shape", g.shape().describe());
            out.put("cells_covered", g.cells());
            out.put("material", describe(g.requested()));
            if (!g.effective().equals(g.requested())) {
                out.put("material_used_in_solver", describe(g.effective()));
            }
            if (!g.warnings().isEmpty()) {
                out.put("warnings", g.warnings());
            }
            out.put("geometry_count", sim.geometry().size());
            return ToolResults.json(out);
        });
    }

    // ------------------------------------------------------------------ add_source

    private ToolDef addSource() {
        Map<String, Object> schema = Schema.object()
                .string("simulation_id", "Simulation id.", true)
                .string("type", "point (default), line (a row of cells radiating together, e.g. a plane-wave "
                        + "emitter) or phased_array (uniform linear array with beam steering).", false,
                        "point", "line", "phased_array")
                .string("wavelet", "sine (continuous wave with smooth start; default), ricker (broadband pulse, "
                        + "frequency = peak), gaussian (broadband pulse, frequency = spectral peak).", false,
                        "sine", "ricker", "gaussian")
                .number("frequency_hz", "Sine frequency or pulse peak frequency [Hz].", true)
                .number("amplitude", "Linear strength, default 1 (arbitrary pressure units).", false)
                .number("x", "point: position; phased_array: array centre [m].", false)
                .number("y", "point: position; phased_array: array centre [m].", false)
                .number("x1", "line start x [m].", false)
                .number("y1", "line start y [m].", false)
                .number("x2", "line end x [m].", false)
                .number("y2", "line end y [m].", false)
                .integer("elements", "phased_array: number of elements (2-256).", false)
                .number("spacing_m", "phased_array: element spacing [m]; keep <= half a wavelength to avoid grating "
                        + "lobes.", false)
                .number("axis_deg", "phased_array: orientation of the array line, 0 = along +x (default 0). Broadside "
                        + "is axis + 90 degrees.", false)
                .number("steer_deg", "phased_array: beam angle from broadside, positive counter-clockwise (default 0).",
                        false)
                .build();
        return new ToolDef("add_source",
                "Add a soft (additive, non-reflecting) pressure source. Sources keep radiating on every run_simulation "
                        + "call. Use a sine for steady-state patterns (standing waves, shadow zones) and a "
                        + "ricker/gaussian pulse for broadband response (room modes, delays, spectra).",
                schema, ToolResults.guarded("add_source", this::doAddSource));
    }

    private McpSchema.CallToolResult doAddSource(Args a) {
        Wavelet wavelet = Wavelet.parse(a.str("wavelet", "sine"), a.requireNum("frequency_hz"));
        double amp = a.num("amplitude", 1);
        String type = a.str("type", "point").toLowerCase();
        return sessions.withSimulation(a.requireStr("simulation_id"), sim -> {
            Simulation.AddedSource added = switch (type) {
                case "point" -> sim.addPointSource(a.requireNum("x"), a.requireNum("y"), wavelet, amp);
                case "line" -> sim.addLineSource(a.requireNum("x1"), a.requireNum("y1"), a.requireNum("x2"),
                        a.requireNum("y2"), wavelet, amp);
                case "phased_array" -> sim.addPhasedArray(a.requireNum("x"), a.requireNum("y"),
                        a.integer("elements", 0), a.requireNum("spacing_m"), a.num("axis_deg", 0),
                        a.num("steer_deg", 0), wavelet, amp);
                default -> throw new PhasorException("type must be point, line or phased_array");
            };
            Source s = added.source();
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("source_id", s.id());
            out.put("type", s.kind());
            out.put("description", s.description());
            out.put("wavelet", wavelet.name());
            out.put("frequency_hz", r(wavelet.frequency()));
            out.put("highest_content_hz", r(wavelet.maxFrequency()));
            out.put("cells", s.cellCount());
            out.put("wavelength_m", r(sim.params().medium().c() / wavelet.frequency()));
            if (!added.warnings().isEmpty()) {
                out.put("warnings", added.warnings());
            }
            return ToolResults.json(out);
        });
    }

    // ------------------------------------------------------------------ add_probe

    private ToolDef addProbe() {
        Map<String, Object> schema = Schema.object()
                .string("simulation_id", "Simulation id.", true)
                .number("x", "Probe x [m].", true)
                .number("y", "Probe y [m].", true)
                .build();
        return new ToolDef("add_probe",
                "Place a virtual microphone that records pressure p(t) at every time step from now on (the most recent "
                        + Probe.CAPACITY + " samples are kept). Read it with get_probe_data or inspect_field.",
                schema, ToolResults.guarded("add_probe", a -> sessions.withSimulation(a.requireStr("simulation_id"),
                sim -> {
                    Probe p = sim.addProbe(a.requireNum("x"), a.requireNum("y"));
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("probe_id", p.id());
                    out.put("x_m", r(p.x()));
                    out.put("y_m", r(p.y()));
                    out.put("sample_interval_s", r(sim.grid().dt()));
                    out.put("probe_count", sim.probes().size());
                    return ToolResults.json(out);
                })));
    }

    // ------------------------------------------------------------------ run_simulation

    private ToolDef runSimulation() {
        Map<String, Object> schema = Schema.object()
                .string("simulation_id", "Simulation id.", true)
                .number("duration_s", "Simulated time to advance [s].", false)
                .integer("steps", "Number of time steps to advance (alternative to duration_s).", false)
                .bool("accumulate", "Accumulate running RMS pressure and mean intensity during this run (default "
                        + "true). Needed for inspect_field fields rms, rms_db and intensity.")
                .bool("reset_accumulators", "Clear the RMS/intensity accumulators before running (default false). "
                        + "Use after reaching steady state so averages exclude the start-up transient.")
                .number("max_wall_seconds", "Real-time budget for this call (default " + (int) DEFAULT_WALL_BUDGET_S
                        + ", max " + (int) MAX_WALL_BUDGET_S + "). If exceeded the run stops early and reports "
                        + "steps_remaining; call again to continue.", false)
                .build();
        return new ToolDef("run_simulation",
                "Advance the FDTD time loop by a duration or number of steps. Returns simulated time, pressure range, "
                        + "acoustic energy and performance. Sound travels ~343 m/s in air, so allow time for waves to "
                        + "cross the domain (and to reach steady state for sine sources).",
                schema, ToolResults.guarded("run_simulation", this::doRun));
    }

    private McpSchema.CallToolResult doRun(Args a) {
        return sessions.withSimulation(a.requireStr("simulation_id"), sim -> {
            long steps;
            if (a.has("steps")) {
                steps = Math.round(a.requireNum("steps"));
            } else if (a.has("duration_s")) {
                steps = (long) Math.ceil(a.requireNum("duration_s") / sim.grid().dt());
            } else {
                throw new PhasorException("give either 'duration_s' or 'steps'");
            }
            if (steps < 1) {
                throw new PhasorException("nothing to run: duration/steps must be positive");
            }
            if (steps > MAX_STEPS_PER_CALL) {
                throw new PhasorException("at most %d steps (%.4g s) per call; split the run into several calls"
                        .formatted(MAX_STEPS_PER_CALL, MAX_STEPS_PER_CALL * sim.grid().dt()));
            }
            double budget = Math.min(MAX_WALL_BUDGET_S, Math.max(1, a.num("max_wall_seconds", DEFAULT_WALL_BUDGET_S)));
            if (a.bool("reset_accumulators", false)) {
                sim.solver().resetAccumulators();
            }
            Simulation.RunResult res = sim.run(steps, budget, a.bool("accumulate", true));
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("simulation_id", sim.id());
            out.put("steps_done", res.stepsDone());
            out.put("steps_requested", steps);
            out.put("truncated", res.truncated());
            out.put("sim_time_s", r(res.time()));
            out.put("total_steps", sim.steps());
            out.put("pressure_max", r(res.maxPressure()));
            out.put("pressure_min", r(res.minPressure()));
            out.put("energy_in_domain_j_per_m", r(res.energyDomain()));
            out.put("accumulated_steps", sim.solver().accumulatedSteps());
            out.put("wall_time_s", r(res.wallSeconds()));
            out.put("cell_updates_per_s", r(res.cellUpdatesPerSecond()));
            if (res.truncated()) {
                out.put("steps_remaining", steps - res.stepsDone());
                out.put("hint", "Wall-clock budget reached; call run_simulation again with steps="
                        + (steps - res.stepsDone()) + " to continue.");
            }
            if (sim.sources().isEmpty()) {
                out.put("warning", "no sources: the field stays zero. Use add_source.");
            }
            return ToolResults.json(out);
        });
    }

    // ------------------------------------------------------------------ inspect_field

    private ToolDef inspectField() {
        Map<String, Object> schema = Schema.object()
                .string("simulation_id", "Simulation id.", true)
                .string("field", "pressure (instantaneous, signed), velocity (instantaneous particle speed), rms "
                        + "(time-averaged RMS pressure), rms_db (RMS in dB below its maximum), intensity (magnitude "
                        + "of time-averaged acoustic intensity), material (impedance map, log scale). Default pressure.",
                        false, "pressure", "velocity", "rms", "rms_db", "intensity", "material")
                .string("scale", "Colour range: 'auto' (default) or a number giving +/- limit (pressure) or maximum "
                        + "(others). Use the same number across calls to compare frames.", false)
                .number("db_range", "Dynamic range of rms_db in dB (default 40).", false)
                .integer("max_px", "Longest side of the plot area in pixels (128-1024, default 512).", false)
                .bool("show_geometry", "Overlay obstacle outlines (default true).")
                .bool("show_sources", "Overlay source markers (default true).")
                .bool("show_probes", "Overlay probe markers (default true).")
                .build();
        return new ToolDef("inspect_field",
                "Render the current field as a PNG heat map (axes in metres, numeric colour bar, obstacles, sources "
                        + "and probes overlaid) plus JSON with value range, location of the peak and per-probe "
                        + "statistics and spectral peaks. Use rms/rms_db/intensity after a run with accumulation for "
                        + "steady-state patterns such as standing waves and shadow zones.",
                schema, ToolResults.guarded("inspect_field", this::doInspect));
    }

    private McpSchema.CallToolResult doInspect(Args a) throws java.io.IOException {
        return sessions.withSimulation(a.requireStr("simulation_id"), sim -> {
            try {
                return inspect(sim, a);
            } catch (java.io.IOException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    private McpSchema.CallToolResult inspect(Simulation sim, Args a) throws java.io.IOException {
        sim.ensureMaterials();
        GridSpec g = sim.grid();
        String field = a.str("field", "pressure").toLowerCase();
        float[] data;
        boolean signed = false;
        io.github.askeita.phasor.render.ColorMaps map = io.github.askeita.phasor.render.ColorMaps.SEQUENTIAL;
        String unit = "a.u.";
        String title;
        String time = "t=%.4g ms".formatted(sim.time() * 1000);
        long acc = sim.solver().accumulatedSteps();
        String accSpan = "last %d steps (%.4g ms)".formatted(acc, acc * g.dt() * 1000);
        switch (field) {
            case "pressure" -> {
                data = sim.solver().physicalPressure();
                signed = true;
                map = io.github.askeita.phasor.render.ColorMaps.DIVERGING;
                unit = "p [a.u.]";
                title = "Pressure, " + time;
            }
            case "velocity" -> {
                data = sim.solver().physicalVelocityMagnitude();
                unit = "|v| [a.u.]";
                title = "Particle speed, " + time;
            }
            case "rms" -> {
                data = requireAccumulated(sim.solver().physicalRms());
                unit = "p_rms [a.u.]";
                title = "RMS pressure over " + accSpan;
            }
            case "intensity" -> {
                data = requireAccumulated(sim.solver().physicalIntensity());
                unit = "|I| [a.u.]";
                title = "Mean intensity over " + accSpan;
            }
            case "rms_db" -> {
                float[] rms = requireAccumulated(sim.solver().physicalRms());
                double range = Math.max(6, a.num("db_range", 40));
                float max = 0;
                for (float v : rms) {
                    max = Math.max(max, v);
                }
                data = new float[rms.length];
                for (int k = 0; k < rms.length; k++) {
                    double db = max > 0 ? 20 * Math.log10(Math.max(rms[k], 1e-30f) / max) : -range;
                    data[k] = (float) Math.max(-range, db);
                }
                unit = "dB re max";
                title = "RMS pressure level over " + accSpan;
            }
            case "material" -> {
                float[] z = sim.solver().physicalImpedance();
                data = new float[z.length];
                for (int k = 0; k < z.length; k++) {
                    data[k] = (float) Math.log10(z[k]);
                }
                map = io.github.askeita.phasor.render.ColorMaps.GRAYSCALE;
                unit = "log10 Z [Rayl]";
                title = "Acoustic impedance rho*c";
            }
            default -> throw new PhasorException("unknown field '" + field + "'");
        }

        Double fixed = parseScale(a.str("scale", "auto"));
        double vmin;
        double vmax;
        if (field.equals("rms_db")) {
            vmin = -Math.max(6, a.num("db_range", 40));
            vmax = 0;
        } else if (field.equals("material")) {
            vmin = Double.MAX_VALUE;
            vmax = -Double.MAX_VALUE;
            for (float v : data) {
                vmin = Math.min(vmin, v);
                vmax = Math.max(vmax, v);
            }
            if (vmax - vmin < 1e-6) {
                vmin -= 0.5;
                vmax += 0.5;
            }
        } else {
            double[] range = io.github.askeita.phasor.render.FieldRenderer.range(data, signed, fixed);
            vmin = range[0];
            vmax = range[1];
        }

        List<java.awt.Shape> obstacles = new ArrayList<>();
        if (a.bool("show_geometry", true)) {
            for (Simulation.GeometryEntry ge : sim.geometry()) {
                obstacles.add(ge.shape().toAwt());
            }
        }
        List<io.github.askeita.phasor.render.FieldRenderer.Marker> sourceMarkers = new ArrayList<>();
        if (a.bool("show_sources", true)) {
            for (Source s : sim.sources()) {
                double mx = 0;
                double my = 0;
                for (int k = 0; k < s.xs().length; k++) {
                    mx += s.xs()[k] / s.xs().length;
                    my += s.ys()[k] / s.ys().length;
                }
                sourceMarkers.add(new io.github.askeita.phasor.render.FieldRenderer.Marker(mx, my, s.id()));
            }
        }
        List<io.github.askeita.phasor.render.FieldRenderer.Marker> probeMarkers = new ArrayList<>();
        if (a.bool("show_probes", true)) {
            for (Probe p : sim.probes()) {
                probeMarkers.add(new io.github.askeita.phasor.render.FieldRenderer.Marker(p.x(), p.y(), p.id()));
            }
        }
        int maxPx = Math.min(1024, Math.max(128, a.integer("max_px", 512)));
        byte[] png = io.github.askeita.phasor.render.FieldRenderer.render(
                new io.github.askeita.phasor.render.FieldRenderer.Request(data, g.nx(), g.ny(), g.dx(), signed, map,
                        vmin, vmax, title, unit, obstacles, sourceMarkers, probeMarkers, maxPx));

        double min = Double.MAX_VALUE;
        double max = -Double.MAX_VALUE;
        int peakIdx = 0;
        double peakAbs = -Double.MAX_VALUE;
        for (int k = 0; k < data.length; k++) {
            min = Math.min(min, data[k]);
            max = Math.max(max, data[k]);
            double score = signed ? Math.abs(data[k]) : data[k];
            if (score > peakAbs) {
                peakAbs = score;
                peakIdx = k;
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("simulation_id", sim.id());
        out.put("field", field);
        out.put("sim_time_s", r(sim.time()));
        out.put("unit", unit);
        out.put("color_scale", Map.of("min", r(vmin), "max", r(vmax)));
        out.put("field_min", r(min));
        out.put("field_max", r(max));
        out.put("peak", Map.of("x_m", r((peakIdx % g.nx() + 0.5) * g.dx()), "y_m", r((peakIdx / g.nx() + 0.5) * g.dx()),
                "value", r(data[peakIdx])));
        if (field.equals("rms") || field.equals("rms_db") || field.equals("intensity")) {
            out.put("accumulated_steps", acc);
        }
        if (!sim.probes().isEmpty()) {
            List<Map<String, Object>> probes = new ArrayList<>();
            for (Probe p : sim.probes()) {
                probes.add(ProbeAnalysis.summary(sim, p, null, 3));
            }
            out.put("probes", probes);
        }
        return ToolResults.imageWithJson(png, out);
    }

    private static float[] requireAccumulated(float[] data) {
        if (data == null) {
            throw new PhasorException("no accumulated statistics yet: call run_simulation with accumulate=true "
                    + "(optionally reset_accumulators=true after the transient) before requesting rms, rms_db or "
                    + "intensity");
        }
        return data;
    }

    private static Double parseScale(String s) {
        if (s == null || s.isBlank() || s.equalsIgnoreCase("auto")) {
            return null;
        }
        try {
            double v = Double.parseDouble(s.trim());
            if (!(v > 0)) {
                throw new PhasorException("scale must be 'auto' or a positive number");
            }
            return v;
        } catch (NumberFormatException e) {
            throw new PhasorException("scale must be 'auto' or a positive number, got '" + s + "'");
        }
    }

    // ------------------------------------------------------------------ get_probe_data

    private ToolDef getProbeData() {
        Map<String, Object> schema = Schema.object()
                .string("simulation_id", "Simulation id.", true)
                .string("probe_id", "Probe id (default: all probes).", false)
                .number("window_s", "Only analyse the most recent window_s seconds (default: everything recorded).",
                        false)
                .integer("max_points", "Maximum time-series points returned per probe (default 200).", false)
                .bool("include_spectrum", "Return FFT peaks and a coarse dB spectrum (default true).")
                .number("f_min_hz", "Lower spectrum limit [Hz] (default 0).", false)
                .number("f_max_hz", "Upper spectrum limit [Hz] (default 3 x simulation f_max).", false)
                .integer("peaks", "Number of spectral peaks to report (default 5).", false)
                .build();
        return new ToolDef("get_probe_data",
                "Numeric probe readings: decimated pressure time series, RMS/max, and a Hann-windowed amplitude "
                        + "spectrum with refined peak frequencies. Use it for quantitative answers (room modes, "
                        + "levels at a listener position, arrival times) instead of reading the image.",
                schema, ToolResults.guarded("get_probe_data", this::doProbeData));
    }

    private McpSchema.CallToolResult doProbeData(Args a) {
        return sessions.withSimulation(a.requireStr("simulation_id"), sim -> {
            List<Probe> selected = new ArrayList<>();
            if (a.has("probe_id")) {
                String pid = a.requireStr("probe_id");
                sim.probes().stream().filter(p -> p.id().equalsIgnoreCase(pid)).forEach(selected::add);
                if (selected.isEmpty()) {
                    throw new PhasorException("unknown probe_id '" + pid + "'. Probes: "
                            + sim.probes().stream().map(Probe::id).toList());
                }
            } else {
                selected.addAll(sim.probes());
            }
            if (selected.isEmpty()) {
                throw new PhasorException("no probes in this simulation: use add_probe first");
            }
            List<Map<String, Object>> list = new ArrayList<>();
            for (Probe p : selected) {
                list.add(ProbeAnalysis.detail(sim, p, a.optNum("window_s"), Math.max(10, a.integer("max_points", 200)),
                        Math.max(1, a.integer("peaks", 5)), a.bool("include_spectrum", true), a.num("f_min_hz", 0),
                        a.num("f_max_hz", 3 * sim.params().fMax())));
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("simulation_id", sim.id());
            out.put("sim_time_s", r(sim.time()));
            out.put("sample_interval_s", r(sim.grid().dt()));
            out.put("probes", list);
            return ToolResults.json(out);
        });
    }

    // ------------------------------------------------------------------ housekeeping tools

    private ToolDef getSimulation() {
        Map<String, Object> schema = Schema.object().string("simulation_id", "Simulation id.", true).build();
        return new ToolDef("get_simulation",
                "Describe a simulation: grid, time, boundaries and every geometry, source and probe with its id.",
                schema, ToolResults.guarded("get_simulation", a -> sessions.withSimulation(a.requireStr("simulation_id"),
                sim -> {
                    GridSpec g = sim.grid();
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("simulation_id", sim.id());
                    out.put("domain_m", Map.of("width", r(g.lengthX()), "height", r(g.lengthY())));
                    out.put("grid", Map.of("nx", g.nx(), "ny", g.ny(), "dx_m", r(g.dx())));
                    out.put("time_step_s", r(g.dt()));
                    out.put("sim_time_s", r(sim.time()));
                    out.put("steps", sim.steps());
                    out.put("f_max_hz", r(sim.params().fMax()));
                    out.put("medium", describe(sim.params().medium()));
                    Walls w = sim.params().walls();
                    out.put("boundaries", Map.of("left", w.left().id(), "right", w.right().id(), "bottom",
                            w.bottom().id(), "top", w.top().id()));
                    List<Map<String, Object>> geo = new ArrayList<>();
                    for (Simulation.GeometryEntry e : sim.geometry()) {
                        geo.add(Map.of("id", e.id(), "shape", e.shape().describe(), "material", e.requested().name(),
                                "cells", e.cells()));
                    }
                    out.put("geometry", geo);
                    List<Map<String, Object>> src = new ArrayList<>();
                    for (Source s : sim.sources()) {
                        src.add(Map.of("id", s.id(), "description", s.description(), "wavelet", s.wavelet().name(),
                                "frequency_hz", r(s.wavelet().frequency()), "amplitude", r(s.amplitude())));
                    }
                    out.put("sources", src);
                    List<Map<String, Object>> prb = new ArrayList<>();
                    for (Probe p : sim.probes()) {
                        prb.add(Map.of("id", p.id(), "x_m", r(p.x()), "y_m", r(p.y()), "samples", p.recorded()));
                    }
                    out.put("probes", prb);
                    return ToolResults.json(out);
                })));
    }

    private ToolDef removeObject() {
        Map<String, Object> schema = Schema.object()
                .string("simulation_id", "Simulation id.", true)
                .string("kind", "What to remove.", true, "geometry", "source", "probe")
                .string("id", "Object id such as G1, S2 or P1.", true)
                .build();
        return new ToolDef("remove_object",
                "Remove a geometry, source or probe by id so you can iterate on a design without recreating the "
                        + "simulation. Fields already in the domain are kept; call reset_simulation to restart.",
                schema, ToolResults.guarded("remove_object", a -> sessions.withSimulation(a.requireStr("simulation_id"),
                sim -> {
                    boolean removed = sim.remove(a.requireStr("kind").toLowerCase(), a.requireStr("id"));
                    if (!removed) {
                        throw new PhasorException("no " + a.requireStr("kind") + " with id '" + a.requireStr("id")
                                + "'. Use get_simulation to list ids.");
                    }
                    return ToolResults.json(Map.of("removed", a.requireStr("id")));
                })));
    }

    private ToolDef resetSimulation() {
        Map<String, Object> schema = Schema.object()
                .string("simulation_id", "Simulation id.", true)
                .bool("clear_scene", "Also delete all geometry, sources and probes (default false).")
                .build();
        return new ToolDef("reset_simulation",
                "Zero all fields, time, probe histories and accumulators. The scene (geometry, sources, probes) is "
                        + "kept unless clear_scene is true.",
                schema, ToolResults.guarded("reset_simulation", a -> sessions.withSimulation(a.requireStr("simulation_id"),
                sim -> {
                    sim.reset(a.bool("clear_scene", false));
                    return ToolResults.json(Map.of("simulation_id", sim.id(), "sim_time_s", 0, "scene_cleared",
                            a.bool("clear_scene", false)));
                })));
    }

    private ToolDef deleteSimulation() {
        Map<String, Object> schema = Schema.object().string("simulation_id", "Simulation id.", true).build();
        return new ToolDef("delete_simulation", "Delete a simulation and free its memory.", schema,
                ToolResults.guarded("delete_simulation", a -> {
                    String id = a.requireStr("simulation_id");
                    if (!sessions.delete(id)) {
                        throw new PhasorException("unknown simulation_id '" + id + "'");
                    }
                    return ToolResults.json(Map.of("deleted", id));
                }));
    }

    private ToolDef listSimulations() {
        return new ToolDef("list_simulations", "List active simulations with grid size, simulated time, memory and idle "
                + "time. Idle simulations are deleted automatically after the session TTL.", Schema.object().build(),
                ToolResults.guarded("list_simulations", a -> {
                    long now = System.currentTimeMillis();
                    List<Map<String, Object>> list = new ArrayList<>();
                    for (Session s : sessions.list()) {
                        Simulation sim = s.simulation();
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("simulation_id", sim.id());
                        m.put("grid", sim.grid().nx() + "x" + sim.grid().ny());
                        m.put("sim_time_s", r(sim.time()));
                        m.put("memory_mb", Math.round(sim.memoryBytes() / 1048576.0 * 10) / 10.0);
                        m.put("idle_s", (now - s.lastAccessMillis()) / 1000);
                        list.add(m);
                    }
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("simulations", list);
                    out.put("memory_in_use_mb", sessions.memoryInUse() >> 20);
                    out.put("memory_budget_mb", sessions.config().memoryBudgetBytes() >> 20);
                    out.put("max_sessions", sessions.config().maxSessions());
                    out.put("ttl_minutes", sessions.config().ttlMillis() / 60000);
                    return ToolResults.json(out);
                }));
    }

    private ToolDef listMaterials() {
        return new ToolDef("list_materials", "List built-in acoustic material presets with density, sound speed, impedance "
                + "and damping.", Schema.object().build(), ToolResults.guarded("list_materials", a -> {
            List<Map<String, Object>> list = new ArrayList<>();
            for (Material m : MaterialLibrary.all().values()) {
                list.add(describe(m));
            }
            return ToolResults.json(Map.of("materials", list, "note", "Reflection at an interface follows "
                    + "R = (Z2 - Z1)/(Z2 + Z1) with Z = rho*c. foam_absorber is impedance-matched to air, so it "
                    + "absorbs without reflecting."));
        }));
    }
}
