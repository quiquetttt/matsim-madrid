package org.matsim.project.madrid.verificacionv;

import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.events.ActivityEndEvent;
import org.matsim.api.core.v01.events.Event;
import org.matsim.api.core.v01.events.LinkEnterEvent;
import org.matsim.api.core.v01.events.LinkLeaveEvent;
import org.matsim.api.core.v01.events.PersonArrivalEvent;
import org.matsim.api.core.v01.events.PersonDepartureEvent;
import org.matsim.api.core.v01.events.PersonEntersVehicleEvent;
import org.matsim.api.core.v01.events.PersonLeavesVehicleEvent;
import org.matsim.api.core.v01.events.PersonStuckEvent;
import org.matsim.api.core.v01.events.TransitDriverStartsEvent;
import org.matsim.api.core.v01.events.VehicleEntersTrafficEvent;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.api.core.v01.population.Population;
import org.matsim.contrib.signals.SignalSystemsConfigGroup;
import org.matsim.contrib.signals.builder.Signals;
import org.matsim.contrib.signals.controller.fixedTime.DefaultPlanbasedSignalSystemController;
import org.matsim.contrib.signals.data.SignalsData;
import org.matsim.contrib.signals.data.SignalsDataLoader;
import org.matsim.contrib.signals.data.signalcontrol.v20.SignalControlData;
import org.matsim.contrib.signals.data.signalcontrol.v20.SignalControlDataFactory;
import org.matsim.contrib.signals.data.signalcontrol.v20.SignalPlanData;
import org.matsim.contrib.signals.data.signalsystems.v20.SignalSystemControllerData;
import org.matsim.contrib.signals.data.signalgroups.v20.SignalGroupData;
import org.matsim.contrib.signals.data.signalgroups.v20.SignalGroupsData;
import org.matsim.contrib.signals.data.signalsystems.v20.SignalData;
import org.matsim.contrib.signals.data.signalsystems.v20.SignalSystemData;
import org.matsim.contrib.signals.data.signalsystems.v20.SignalSystemsData;
import org.matsim.contrib.signals.events.SignalGroupStateChangedEvent;
import org.matsim.contrib.signals.model.Signal;
import org.matsim.contrib.signals.model.SignalSystem;
import org.matsim.contrib.signals.utils.SignalUtils;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.ControllerConfigGroup;
import org.matsim.core.config.groups.QSimConfigGroup;
import org.matsim.core.config.groups.ReplanningConfigGroup;
import org.matsim.core.config.groups.RoutingConfigGroup;
import org.matsim.core.config.groups.ScoringConfigGroup;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.controler.Controler;
import org.matsim.core.controler.OutputDirectoryHierarchy;
import org.matsim.core.controler.OutputDirectoryLogging;
import org.matsim.core.events.handler.BasicEventHandler;
import org.matsim.core.network.NetworkChangeEvent;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.network.algorithms.TransportModeNetworkFilter;
import org.matsim.core.network.turnRestrictions.DisallowedNextLinks;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.population.routes.RouteUtils;
import org.matsim.core.router.TripStructureUtils;
import org.matsim.core.router.costcalculators.OnlyTimeDependentTravelDisutility;
import org.matsim.core.router.costcalculators.TravelDisutilityFactory;
import org.matsim.core.router.util.TravelDisutility;
import org.matsim.core.router.util.TravelTime;
import org.matsim.core.router.speedy.SpeedyALTFactory;
import org.matsim.core.router.util.LeastCostPathCalculator;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.trafficmonitoring.FreeSpeedTravelTime;
import org.matsim.pt.transitSchedule.api.Departure;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitScheduleFactory;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;
import org.matsim.pt.utils.TransitScheduleValidator;
import org.matsim.vehicles.Vehicle;
import org.matsim.vehicles.VehicleType;
import org.matsim.vehicles.VehicleUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Casos minimos con resultado conocido a mano para detectar errores de mecanismo antes de usar la red de Madrid.
 * Red, agentes y parametros totalmente artificiales (demostracion_sintetica). No sustituyen a pruebas sobre V.
 *
 * Cada esperado esta escrito aqui a partir del grafo dibujado en el comentario; no se deriva del codigo probado.
 * Uso: CasosMinimos dirSalidaNuevo [--solo ID,ID]
 */
public final class CasosMinimos {

	public record Resultado(String id, String mecanismo, String capa, String esperado, String observado, boolean superado, String lectura) {
	}

	private static final List<Resultado> RES = new ArrayList<>();
	private static Path salida;
	private static final List<String> MODOS = List.of("car", "motorcycle", "bus");

	private CasosMinimos() {
	}

	public static void main(String[] args) throws IOException {
		salida = Path.of(args[0]);
		if (Files.exists(salida)) {
			throw new IllegalStateException("La salida ya existe: " + salida);
		}
		Files.createDirectories(salida);
		Set<String> solo = args.length > 2 ? new HashSet<>(Arrays.asList(args[2].split(","))) : null;
		Map<String, Caso> casos = new LinkedHashMap<>();
		casos.put("M01", CasosMinimos::m01Bidireccional);
		casos.put("M02", CasosMinimos::m02SentidoUnico);
		casos.put("M03", CasosMinimos::m03ExcepcionModal);
		casos.put("M04", CasosMinimos::m04GiroProhibido);
		casos.put("M05", CasosMinimos::m05VariosEnlaces);
		casos.put("M06", CasosMinimos::m06RutaImposible);
		casos.put("M07", CasosMinimos::m07Barrera);
		casos.put("M08", CasosMinimos::m08Temporal);
		casos.put("M09", CasosMinimos::m09Semaforo);
		casos.put("M10", CasosMinimos::m10Prioridad);
		casos.put("M11", CasosMinimos::m11QsimGiro);
		casos.put("M12", CasosMinimos::m12QsimModo);
		casos.put("M13", CasosMinimos::m13CaidaEnlaceCercano);
		casos.put("M14", CasosMinimos::m14Consistencia);
		casos.put("M15", CasosMinimos::m15Capacidad);
		casos.put("M16", CasosMinimos::m16Discretizacion);
		casos.put("M17", CasosMinimos::m17ServicioBus);
		casos.put("M18", CasosMinimos::m18ConductorPasajero);
		casos.put("M19", CasosMinimos::m19TipoVehiculo);
		casos.put("M20", CasosMinimos::m20Replanificacion);
		casos.put("M21", CasosMinimos::m21AccesoFinalista);
		for (Map.Entry<String, Caso> e : casos.entrySet()) {
			if (solo != null && !solo.contains(e.getKey())) {
				continue;
			}
			try {
				e.getValue().run();
			} catch (Exception ex) {
				RES.add(new Resultado(e.getKey(), "excepcion no prevista en el arnes", "arnes", "sin excepcion", resumen(ex), false, "Revisar el caso"));
			} finally {
				OutputDirectoryLogging.closeOutputDirLogging();
			}
			escribir();
		}
		escribir();
		long ok = RES.stream().filter(Resultado::superado).count();
		System.out.println("RESULTADO " + ok + "/" + RES.size());
		RES.forEach(r -> System.out.println((r.superado ? "OK   " : "FALLA") + " " + r.id + " " + r.mecanismo + " | obs: " + r.observado));
	}

	private interface Caso {
		void run() throws Exception;
	}

	// ---------------------------------------------------------------- utilidades

	private static void escribir() throws IOException {
		StringBuilder b = new StringBuilder("[\n");
		for (int i = 0; i < RES.size(); i++) {
			Resultado r = RES.get(i);
			b.append("{\"id\":").append(q(r.id)).append(",\"mecanismo\":").append(q(r.mecanismo)).append(",\"capa\":").append(q(r.capa)).append(",\"esperado\":").append(q(r.esperado))
					.append(",\"observado\":").append(q(r.observado)).append(",\"superado\":").append(r.superado).append(",\"lectura\":").append(q(r.lectura)).append("}").append(i + 1 < RES.size() ? ",\n" : "\n");
		}
		b.append("]\n");
		Files.writeString(salida.resolve("resultados_minimos.json"), b.toString(), StandardCharsets.UTF_8);
	}

	private static String q(String s) {
		return "\"" + s.replace("\\", "\\\\").replace("\"", "'").replace("\n", " ").replace("\r", " ").replace("\t", " ") + "\"";
	}

	private static String resumen(Throwable t) {
		StringBuilder b = new StringBuilder();
		Throwable x = t;
		int n = 0;
		while (x != null && n < 6) {
			b.append(x.getClass().getSimpleName()).append(": ").append(x.getMessage()).append(" | ");
			x = x.getCause();
			n++;
		}
		return b.length() > 700 ? b.substring(0, 700) : b.toString();
	}

	private static Config cfg(String caso, int iteraciones) {
		Config c = ConfigUtils.createConfig();
		c.controller().setOutputDirectory(salida.resolve(caso).toString());
		c.controller().setOverwriteFileSetting(OutputDirectoryHierarchy.OverwriteFileSetting.failIfDirectoryExists);
		c.controller().setFirstIteration(0);
		c.controller().setLastIteration(iteraciones);
		c.controller().setCreateGraphs(false);
		c.controller().setCreateGraphsInterval(0);
		c.controller().setWriteTripsInterval(0);
		c.controller().setLegHistogramInterval(0);
		c.controller().setLegDurationsInterval(0);
		c.controller().setWriteEventsInterval(Math.max(iteraciones, 1));
		c.controller().setWritePlansInterval(Math.max(iteraciones, 1));
		c.controller().setDumpDataAtEnd(true);
		c.controller().setCompressionType(ControllerConfigGroup.CompressionType.gzip);
		c.global().setCoordinateSystem("EPSG:25830");
		c.global().setRandomSeed(4711);
		c.global().setNumberOfThreads(1);
		c.qsim().setNumberOfThreads(1);
		c.qsim().setMainModes(MODOS);
		c.qsim().setVehiclesSource(QSimConfigGroup.VehiclesSource.modeVehicleTypesFromVehiclesData);
		c.qsim().setStartTime(0);
		c.qsim().setEndTime(30 * 3600);
		c.qsim().setStuckTime(3600);
		c.qsim().setFlowCapFactor(1.0);
		c.qsim().setStorageCapFactor(1.0);
		c.routing().setNetworkModes(MODOS);
		c.routing().setAccessEgressType(RoutingConfigGroup.AccessEgressType.none);
		c.routing().setNetworkRouteConsistencyCheck(RoutingConfigGroup.NetworkRouteConsistencyCheck.disable);
		c.routing().clearTeleportedModeParams();
		c.routing().addTeleportedModeParams(new RoutingConfigGroup.TeleportedModeParams("walk").setTeleportedModeSpeed(1.0).setBeelineDistanceFactor(1.3));
		c.routing().addTeleportedModeParams(new RoutingConfigGroup.TeleportedModeParams("ride").setTeleportedModeSpeed(10.0).setBeelineDistanceFactor(1.3));
		c.travelTimeCalculator().setAnalyzedModes(new HashSet<>(MODOS));
		c.travelTimeCalculator().setSeparateModes(true);
		for (String a : List.of("h", "w")) {
			c.scoring().addActivityParams(new ScoringConfigGroup.ActivityParams(a).setTypicalDuration(8 * 3600));
		}
		for (String m : MODOS) {
			c.scoring().getOrCreateModeParams(m);
		}
		c.replanning().addStrategySettings(new ReplanningConfigGroup.StrategySettings().setStrategyName("ChangeExpBeta").setWeight(1.0));
		return c;
	}

	private static void vehiculos(Scenario s) {
		tipo(s, "car", 50, 1.0);
		tipo(s, "motorcycle", 50, 0.5);
		tipo(s, "bus", 100 / 3.6, 2.5);
	}

	private static VehicleType tipo(Scenario s, String m, double maxV, double pcu) {
		VehicleType t = VehicleUtils.createVehicleType(Id.create(m, VehicleType.class));
		t.setNetworkMode(m);
		t.setMaximumVelocity(maxV);
		t.setPcuEquivalents(pcu);
		s.getVehicles().addVehicleType(t);
		return t;
	}

	private static void nodos(Network n, String def) {
		for (String d : def.split(";")) {
			String[] c = d.trim().split(" ");
			n.addNode(n.getFactory().createNode(Id.createNodeId(c[0]), new Coord(Double.parseDouble(c[1]), Double.parseDouble(c[2]))));
		}
	}

	/** id from to longitud v capacidad carriles modos */
	private static void enlaces(Network n, String def) {
		for (String d : def.split(";")) {
			String[] c = d.trim().split(" ");
			Link l = n.getFactory().createLink(Id.createLinkId(c[0]), n.getNodes().get(Id.createNodeId(c[1])), n.getNodes().get(Id.createNodeId(c[2])));
			l.setLength(Double.parseDouble(c[3]));
			l.setFreespeed(Double.parseDouble(c[4]));
			l.setCapacity(Double.parseDouble(c[5]));
			l.setNumberOfLanes(Double.parseDouble(c[6]));
			Set<String> m = new HashSet<>();
			if (!c[7].equals("-")) {
				m.addAll(Arrays.asList(c[7].split(",")));
			}
			l.setAllowedModes(m);
			n.addLink(l);
		}
	}

	private static void prohibir(Network n, String desde, String modo, String... seq) {
		Link l = n.getLinks().get(Id.createLinkId(desde));
		DisallowedNextLinks d = NetworkUtils.getDisallowedNextLinks(l);
		if (d == null) {
			d = new DisallowedNextLinks();
			NetworkUtils.setDisallowedNextLinks(l, d);
		}
		List<Id<Link>> s = new ArrayList<>();
		for (String x : seq) {
			s.add(Id.createLinkId(x));
		}
		d.addDisallowedLinkSequence(modo, s);
	}

	private static Person agente(Scenario s, String id, String modo, String desde, String hasta, double hora, String... ruta) {
		Population p = s.getPopulation();
		Person a = p.getFactory().createPerson(Id.createPersonId(id));
		Plan plan = p.getFactory().createPlan();
		Link ld = s.getNetwork().getLinks().get(Id.createLinkId(desde));
		Link lh = s.getNetwork().getLinks().get(Id.createLinkId(hasta));
		Activity h = p.getFactory().createActivityFromLinkId("h", ld.getId());
		h.setCoord(ld.getCoord());
		h.setEndTime(hora);
		plan.addActivity(h);
		Leg leg = p.getFactory().createLeg(modo);
		TripStructureUtils.setRoutingMode(leg, modo);
		if (ruta.length > 0) {
			List<Id<Link>> medio = new ArrayList<>();
			for (int i = 1; i < ruta.length - 1; i++) {
				medio.add(Id.createLinkId(ruta[i]));
			}
			leg.setRoute(RouteUtils.createLinkNetworkRouteImpl(Id.createLinkId(ruta[0]), medio, Id.createLinkId(ruta[ruta.length - 1])));
		}
		plan.addLeg(leg);
		Activity w = p.getFactory().createActivityFromLinkId("w", lh.getId());
		w.setCoord(lh.getCoord());
		plan.addActivity(w);
		a.addPlan(plan);
		a.setSelectedPlan(plan);
		a.getAttributes().putAttribute("demostracion_sintetica", Boolean.TRUE);
		p.addPerson(a);
		return a;
	}

	/** Traza de eventos de la ultima iteracion. */
	static final class Traza implements BasicEventHandler {
		final Map<String, List<String>> rutas = new TreeMap<>();
		final Map<String, Double> salidaP = new HashMap<>();
		final Map<String, Double> llegada = new HashMap<>();
		final Map<String, String> llegadaEnlace = new HashMap<>();
		final List<String> atascados = new ArrayList<>();
		final Map<String, List<Double>> salidasEnlace = new HashMap<>();
		final Map<String, List<Double>> entradasEnlace = new HashMap<>();
		final List<String> paradas = new ArrayList<>();
		final List<String> subidas = new ArrayList<>();
		final List<String> bajadas = new ArrayList<>();
		final Set<String> vehiculosTrafico = new HashSet<>();
		int cambiosSemaforo = 0;
		int conductoresPt = 0;
		final Map<String, Integer> ocup = new HashMap<>();
		final Map<String, Integer> ocupMax = new HashMap<>();

		@Override
		public void reset(int iter) {
			rutas.clear();
			salidaP.clear();
			llegada.clear();
			llegadaEnlace.clear();
			atascados.clear();
			salidasEnlace.clear();
			entradasEnlace.clear();
			paradas.clear();
			subidas.clear();
			bajadas.clear();
			vehiculosTrafico.clear();
			ocup.clear();
			ocupMax.clear();
			cambiosSemaforo = 0;
			conductoresPt = 0;
		}

		private void ent(String l) {
			int v = ocup.merge(l, 1, Integer::sum);
			ocupMax.merge(l, v, Math::max);
		}

		@Override
		public void handleEvent(Event e) {
			if (e instanceof VehicleEntersTrafficEvent v) {
				rutas.computeIfAbsent(v.getVehicleId().toString(), x -> new ArrayList<>()).add(v.getLinkId().toString());
				vehiculosTrafico.add(v.getVehicleId().toString());
			} else if (e instanceof LinkEnterEvent l) {
				rutas.computeIfAbsent(l.getVehicleId().toString(), x -> new ArrayList<>()).add(l.getLinkId().toString());
				entradasEnlace.computeIfAbsent(l.getLinkId().toString(), x -> new ArrayList<>()).add(l.getTime());
				ent(l.getLinkId().toString());
			} else if (e instanceof LinkLeaveEvent l) {
				salidasEnlace.computeIfAbsent(l.getLinkId().toString(), x -> new ArrayList<>()).add(l.getTime());
				ocup.merge(l.getLinkId().toString(), -1, Integer::sum);
			} else if (e instanceof PersonDepartureEvent d) {
				salidaP.put(d.getPersonId().toString(), d.getTime());
			} else if (e instanceof PersonArrivalEvent a) {
				llegada.put(a.getPersonId().toString(), a.getTime());
				llegadaEnlace.put(a.getPersonId().toString(), a.getLinkId().toString());
			} else if (e instanceof PersonStuckEvent s) {
				atascados.add(s.getPersonId().toString());
			} else if (e instanceof SignalGroupStateChangedEvent) {
				cambiosSemaforo++;
			} else if (e instanceof TransitDriverStartsEvent) {
				conductoresPt++;
			} else if (e instanceof PersonEntersVehicleEvent p) {
				subidas.add(p.getPersonId() + "@" + p.getVehicleId());
			} else if (e instanceof PersonLeavesVehicleEvent p) {
				bajadas.add(p.getPersonId() + "@" + p.getVehicleId());
			} else if (e.getEventType().equals("VehicleArrivesAtFacility")) {
				paradas.add(e.getAttributes().get("facility"));
			}
		}

		List<String> ruta(String agente, String modo) {
			// MATSim 2026.0 nombra el vehiculo de car como la persona y el de otros modos persona_modo.
			return rutas.getOrDefault(agente + "_" + modo, rutas.getOrDefault(agente, List.of()));
		}

		double tt(String a) {
			return llegada.getOrDefault(a, Double.NaN) - salidaP.getOrDefault(a, Double.NaN);
		}
	}

	private static Traza correr(Scenario s, GuardiaGirosQSim g) {
		Controler c = new Controler(s);
		Traza t = new Traza();
		c.addOverridingModule(new AbstractModule() {
			@Override
			public void install() {
				addEventHandlerBinding().toInstance(t);
			}
		});
		if (g != null) {
			GuardiaGirosQSim.instalar(c, s, g);
		}
		c.run();
		return t;
	}

	private static List<String> rutaRouter(Network red, String modo, String a, String b) {
		Network s = NetworkUtils.createNetwork();
		new TransportModeNetworkFilter(red).filter(s, Set.of(modo));
		FreeSpeedTravelTime tt = new FreeSpeedTravelTime();
		LeastCostPathCalculator r = new SpeedyALTFactory().createPathCalculator(s, new OnlyTimeDependentTravelDisutility(tt), tt);
		LeastCostPathCalculator.Path p = r.calcLeastCostPath(s.getLinks().get(Id.createLinkId(a)), s.getLinks().get(Id.createLinkId(b)), 0, null, null);
		if (p == null) {
			return null;
		}
		List<String> o = new ArrayList<>();
		o.add(a);
		p.links.forEach(l -> o.add(l.getId().toString()));
		o.add(b);
		return o;
	}

	private static void anota(String id, String mec, String capa, String esp, String obs, boolean ok, String lectura) {
		RES.add(new Resultado(id, mec, capa, esp, obs, ok, lectura));
	}

	private static Scenario esc(Config c) {
		Scenario s = ScenarioUtils.createScenario(c);
		vehiculos(s);
		return s;
	}

	private static final String DIAMANTE_NODOS = "S 0 0;A 1000 0;B 2000 0;T 3000 0;C 1000 1000;D 2000 1000";
	private static final String TODOS = "car,motorcycle,bus";

	/** S->A->B->T directo; A->C->D->B rodeo. Modos de AB parametrizables. */
	private static void diamante(Network n, String modosAB) {
		nodos(n, DIAMANTE_NODOS);
		enlaces(n, "SA S A 1000 10 3600 1 " + TODOS + ";AB A B 1000 10 3600 1 " + modosAB + ";BT B T 1000 10 3600 1 " + TODOS
				+ ";AC A C 1000 10 3600 1 " + TODOS + ";CD C D 1000 10 3600 1 " + TODOS + ";DB D B 1000 10 3600 1 " + TODOS);
	}

	// ---------------------------------------------------------------- casos

	private static void m01Bidireccional() {
		Scenario s = esc(cfg("M01", 0));
		Network n = s.getNetwork();
		nodos(n, "S 0 0;A 1000 0;B 2000 0;T 3000 0");
		enlaces(n, "SA S A 1000 10 3600 1 " + TODOS + ";AB A B 1000 10 3600 1 " + TODOS + ";BT B T 1000 10 3600 1 " + TODOS + ";TB T B 1000 10 3600 1 " + TODOS + ";BA B A 1000 10 3600 1 " + TODOS + ";AS A S 1000 10 3600 1 " + TODOS);
		agente(s, "ida", "car", "SA", "BT", 8 * 3600);
		agente(s, "vuelta", "car", "TB", "AS", 8 * 3600);
		Traza t = correr(s, null);
		List<String> e1 = List.of("SA", "AB", "BT");
		List<String> e2 = List.of("TB", "BA", "AS");
		boolean ok = t.ruta("ida", "car").equals(e1) && t.ruta("vuelta", "car").equals(e2) && t.tt("ida") >= 200 && t.tt("ida") <= 206;
		anota("M01", "Enlace bidireccional: ida y vuelta por enlaces distintos", "router+qsim", "ida " + e1 + " vuelta " + e2 + "; tt 200-206 s", "ida " + t.ruta("ida", "car") + " vuelta " + t.ruta("vuelta", "car") + " tt " + t.tt("ida"), ok, "Mecanismo basico correcto");
	}

	private static void m02SentidoUnico() {
		Scenario s = esc(cfg("M02", 0));
		Network n = s.getNetwork();
		nodos(n, "S 0 0;A 1000 0;B 2000 0;T 3000 0");
		enlaces(n, "SA S A 1000 10 3600 1 " + TODOS + ";AB A B 1000 10 3600 1 " + TODOS + ";BT B T 1000 10 3600 1 " + TODOS + ";TB T B 1000 10 3600 1 " + TODOS + ";AS A S 1000 10 3600 1 " + TODOS);
		List<String> inversa = rutaRouter(n, "car", "TB", "AS");
		agente(s, "ida", "car", "SA", "BT", 8 * 3600);
		Traza t = correr(s, null);
		boolean ok = inversa == null && t.ruta("ida", "car").equals(List.of("SA", "AB", "BT"));
		anota("M02", "Sentido unico: la vuelta por AB no existe", "router+qsim", "inversa sin ruta; ida [SA, AB, BT]", "inversa " + inversa + "; ida " + t.ruta("ida", "car"), ok, "El router devuelve null en vez de circular contra sentido");
	}

	private static void m03ExcepcionModal() {
		Scenario s = esc(cfg("M03", 0));
		diamante(s.getNetwork(), "bus");
		for (String m : MODOS) {
			agente(s, m, m, "SA", "BT", 8 * 3600);
		}
		Traza t = correr(s, null);
		List<String> rodeo = List.of("SA", "AC", "CD", "DB", "BT");
		List<String> dir = List.of("SA", "AB", "BT");
		boolean ok = t.ruta("car", "car").equals(rodeo) && t.ruta("motorcycle", "motorcycle").equals(rodeo) && t.ruta("bus", "bus").equals(dir);
		anota("M03", "Excepcion modal: AB solo bus", "router+qsim", "car/moto rodeo; bus directo", "car " + t.ruta("car", "car") + " moto " + t.ruta("motorcycle", "motorcycle") + " bus " + t.ruta("bus", "bus"), ok, "allowedModes se respeta al enrutar");
	}

	private static void m04GiroProhibido() {
		Scenario s = esc(cfg("M04", 0));
		diamante(s.getNetwork(), TODOS);
		prohibir(s.getNetwork(), "SA", "car", "AB");
		for (String m : MODOS) {
			agente(s, m, m, "SA", "BT", 8 * 3600);
		}
		Traza t = correr(s, null);
		boolean ok = t.ruta("car", "car").equals(List.of("SA", "AC", "CD", "DB", "BT")) && t.ruta("motorcycle", "motorcycle").equals(List.of("SA", "AB", "BT")) && t.ruta("bus", "bus").equals(List.of("SA", "AB", "BT"));
		anota("M04", "Giro prohibido solo a car con alternativa legal", "router+qsim", "car rodeo; moto y bus directo", "car " + t.ruta("car", "car") + " moto " + t.ruta("motorcycle", "motorcycle") + " bus " + t.ruta("bus", "bus"), ok, "DisallowedNextLinks por modo actua en el enrutado del Controler");
		// Limite: el destino es justo el enlace vetado. A SA->AB no se puede llegar legalmente sin pasar por S de nuevo.
		Scenario s2 = esc(cfg("M04b", 0));
		diamante(s2.getNetwork(), TODOS);
		prohibir(s2.getNetwork(), "SA", "car", "AB");
		List<String> r2 = rutaRouter(s2.getNetwork(), "car", "SA", "AB");
		agente(s2, "a", "car", "SA", "AB", 8 * 3600);
		Traza t2 = correr(s2, null);
		anota("M04b", "Giro prohibido cuando el enlace vetado es el destino", "router", "Requisito: sin ruta legal, el router no la devuelve", "router " + r2 + "; controler " + t2.ruta("a", "car"), r2 == null,
				"SpeedyALT termina en toLink.getFromNode() y no evalua la entrada al enlace de destino: el ultimo movimiento queda sin comprobar. Se filtran destinos y lo vigila la guardia");
	}

	private static void m05VariosEnlaces() {
		Scenario s = esc(cfg("M05", 0));
		Network n = s.getNetwork();
		nodos(n, "S 0 0;X 0 500;A 1000 0;B 2000 0;T 3000 0;C 1000 1000;E 2000 -1000;Z 4000 0");
		enlaces(n, "SA S A 1000 10 3600 1 " + TODOS + ";XA X A 1000 10 3600 1 " + TODOS + ";AB A B 1000 10 3600 1 " + TODOS + ";BT B T 1000 10 3600 1 " + TODOS + ";AC A C 1000 10 3600 1 " + TODOS + ";CB C B 1000 10 3600 1 " + TODOS + ";BE B E 1000 10 3600 1 " + TODOS + ";ET E T 1000 10 3600 1 " + TODOS + ";TZ T Z 1000 10 3600 1 " + TODOS);
		prohibir(n, "SA", "car", "AB", "BT");
		agente(s, "a1", "car", "SA", "TZ", 8 * 3600);
		agente(s, "a2", "car", "XA", "TZ", 8 * 3600);
		agente(s, "a3", "car", "SA", "ET", 8 * 3600);
		agente(s, "a4", "car", "SA", "BT", 8 * 3600);
		Traza t = correr(s, null);
		// a1: SA,AC,CB,BT,TZ y SA,AB,BE,ET,TZ empatan en longitud; ambas evitan la secuencia.
		List<String> r1 = t.ruta("a1", "car");
		boolean evita = !r1.toString().contains("SA, AB, BT") && r1.get(0).equals("SA") && r1.get(r1.size() - 1).equals("TZ");
		boolean ok = evita && t.ruta("a2", "car").equals(List.of("XA", "AB", "BT", "TZ")) && t.ruta("a3", "car").equals(List.of("SA", "AB", "BE", "ET"));
		anota("M05", "Restriccion de varios enlaces SA->AB->BT con destino posterior", "router+qsim", "a1 evita la secuencia; a2 (otro inicio) la usa; a3 usa el prefijo sin completar", "a1 " + r1 + " a2 " + t.ruta("a2", "car") + " a3 " + t.ruta("a3", "car"), ok, "Secuencias multienlace operativas y no degradadas a giro simple");
		boolean ok4 = t.ruta("a4", "car").equals(List.of("SA", "AC", "CB", "BT"));
		anota("M05a", "Misma restriccion cuando su ultimo enlace es el destino", "router", "a4 evita la secuencia: [SA, AC, CB, BT]", "a4 " + t.ruta("a4", "car"), ok4, "Limite de MATSim 2026.0: SpeedyALT.calcLeastCostPath acaba en el nodo origen del destino sin evaluar la ultima entrada");
	}

	private static void m06RutaImposible() {
		Scenario s = esc(cfg("M06", 0));
		Network n = s.getNetwork();
		nodos(n, "S 0 0;A 1000 0;B 5000 0;T 6000 0");
		enlaces(n, "SA S A 1000 10 3600 1 " + TODOS + ";BT B T 1000 10 3600 1 " + TODOS);
		List<String> r = rutaRouter(n, "car", "SA", "BT");
		agente(s, "x", "car", "SA", "BT", 8 * 3600);
		String obs;
		boolean falla = false;
		try {
			correr(s, null);
			obs = "el Controler termino sin error";
		} catch (RuntimeException e) {
			obs = resumen(e);
			falla = true; // la causa "No route found" queda en el log; la excepcion final es generica
		}
		anota("M06", "Ruta imposible", "router+controler", "router null; Controler aborta", "router " + r + "; controler: " + obs, r == null && falla, "Una sola ruta imposible aborta toda la ejecucion: exige filtrar antes y registrar");
	}

	private static void m07Barrera() {
		Scenario s = esc(cfg("M07a", 0));
		diamante(s.getNetwork(), "motorcycle");
		for (String m : MODOS) {
			agente(s, m, m, "SA", "BT", 8 * 3600);
		}
		Traza t = correr(s, null);
		boolean ok = t.ruta("car", "car").size() == 5 && t.ruta("bus", "bus").size() == 5 && t.ruta("motorcycle", "motorcycle").size() == 3;
		anota("M07a", "Barrera con permiso conocido por modo (moto si; coche y bus no)", "router+qsim", "moto atraviesa; coche y bus rodean", "car " + t.ruta("car", "car") + " moto " + t.ruta("motorcycle", "motorcycle") + " bus " + t.ruta("bus", "bus"), ok, "Permiso modal explicito funciona. No demuestra el permiso real de ninguna barrera");

		Scenario s2 = esc(cfg("M07b", 0));
		Network n2 = s2.getNetwork();
		nodos(n2, DIAMANTE_NODOS + ";Z 4000 0");
		enlaces(n2, "SA S A 1000 10 3600 1 " + TODOS + ";AB A B 1000 10 3600 1 " + TODOS + ";BT B T 1000 10 3600 1 " + TODOS + ";AC A C 1000 10 3600 1 " + TODOS + ";CD C D 1000 10 3600 1 " + TODOS + ";DB D B 1000 10 3600 1 " + TODOS + ";TZ T Z 1000 10 3600 1 " + TODOS);
		prohibir(n2, "AB", "car", "BT");
		agente(s2, "acerca", "car", "SA", "AB", 8 * 3600);
		agente(s2, "cruza", "car", "SA", "TZ", 8 * 3600);
		Traza t2 = correr(s2, null);
		boolean ok2 = t2.ruta("acerca", "car").equals(List.of("SA", "AB")) && t2.llegada.containsKey("acerca") && t2.ruta("cruza", "car").equals(List.of("SA", "AC", "CD", "DB", "BT", "TZ"));
		anota("M07b", "Barrera como movimiento: acercarse a B permitido, atravesarla no", "router+qsim", "acerca [SA, AB]; cruza rodea hasta TZ", "acerca " + t2.ruta("acerca", "car") + "; cruza " + t2.ruta("cruza", "car"), ok2, "Separa aproximacion y paso. V hoy no lo usa: bloquea el enlace incidente completo");
	}

	private static void m08Temporal() {
		// a: cierre extremo (0,001 m/s). b: reduccion moderada (0,5 m/s, 2000 s en el enlace), mismo calendario.
		for (Object[] v : new Object[][]{{"M08a", 0.001}, {"M08b", 0.5}}) {
			String id = (String) v[0];
			Config c = cfg(id, 0);
			c.network().setTimeVariantNetwork(true);
			Scenario s = esc(c);
			Network n = s.getNetwork();
			nodos(n, "S 0 0;A 1000 0;B 2000 0;T 3000 0;C 1000 1000");
			enlaces(n, "SA S A 1000 10 3600 1 " + TODOS + ";AB A B 1000 10 3600 1 " + TODOS + ";BT B T 1000 10 3600 1 " + TODOS + ";AC A C 1000 10 3600 1 " + TODOS + ";CB C B 1000 10 3600 1 " + TODOS);
			Link ab = n.getLinks().get(Id.createLinkId("AB"));
			NetworkChangeEvent cierre = new NetworkChangeEvent(8 * 3600);
			cierre.addLink(ab);
			cierre.setFreespeedChange(new NetworkChangeEvent.ChangeValue(NetworkChangeEvent.ChangeType.ABSOLUTE_IN_SI_UNITS, (Double) v[1]));
			NetworkUtils.addNetworkChangeEvent(n, cierre);
			NetworkChangeEvent apertura = new NetworkChangeEvent(10 * 3600);
			apertura.addLink(ab);
			apertura.setFreespeedChange(new NetworkChangeEvent.ChangeValue(NetworkChangeEvent.ChangeType.ABSOLUTE_IN_SI_UNITS, 10));
			NetworkUtils.addNetworkChangeEvent(n, apertura);
			agente(s, "antes", "car", "SA", "BT", 7 * 3600);
			agente(s, "durante", "car", "SA", "BT", 9 * 3600);
			agente(s, "despues", "car", "SA", "BT", 11 * 3600);
			Traza t = correr(s, null);
			List<String> dir = List.of("SA", "AB", "BT");
			List<String> rod = List.of("SA", "AC", "CB", "BT");
			boolean ok = t.ruta("antes", "car").equals(dir) && t.ruta("durante", "car").equals(rod) && t.ruta("despues", "car").equals(dir);
			anota(id, "Restriccion temporal antes, durante y despues, emulada con NetworkChangeEvent a " + v[1] + " m/s", "router+qsim", "directo, rodeo, directo", "antes " + t.ruta("antes", "car") + " durante " + t.ruta("durante", "car") + " despues " + t.ruta("despues", "car"), ok,
					"Emula por coste, sin cambiar allowedModes: no es prohibicion legal ni evalua opening_hours. Con valor extremo la consolidacion FIFO de TravelTimeCalculator (tiempo de un intervalo >= anterior - 900 s) mantiene el desvio tras reabrir");
		}
	}

	private static SignalsData datosSemaforo(Config c) {
		SignalSystemsConfigGroup g = ConfigUtils.addOrGetModule(c, SignalSystemsConfigGroup.GROUP_NAME, SignalSystemsConfigGroup.class);
		g.setUseSignalSystems(true);
		SignalsData d = new SignalsDataLoader(c).loadSignalsData();
		SignalSystemsData systems = d.getSignalSystemsData();
		SignalGroupsData groups = d.getSignalGroupsData();
		SignalControlData control = d.getSignalControlData();
		Id<SignalSystem> sid = Id.create("sB", SignalSystem.class);
		SignalSystemData sys = systems.getFactory().createSignalSystemData(sid);
		systems.addSignalSystemData(sys);
		SignalData sig = systems.getFactory().createSignalData(Id.create("1", Signal.class));
		sig.setLinkId(Id.createLinkId("AB"));
		sys.addSignalData(sig);
		SignalUtils.createAndAddSignalGroups4Signals(groups, sys);
		SignalControlDataFactory f = control.getFactory();
		SignalSystemControllerData ctrl = f.createSignalSystemControllerData(sid);
		ctrl.setControllerIdentifier(DefaultPlanbasedSignalSystemController.IDENTIFIER);
		control.addSignalSystemControllerData(ctrl);
		SignalPlanData plan = SignalUtils.createSignalPlan(f, 60, 0);
		ctrl.addSignalPlanData(plan);
		for (SignalGroupData gr : groups.getSignalGroupDataBySystemId(sid).values()) {
			plan.addSignalGroupSettings(SignalUtils.createSetting4SignalGroup(f, gr.getId(), 0, 30));
		}
		return d;
	}

	private static void m09Semaforo() {
		// Sin senal
		Scenario s0 = esc(cfg("M09sin", 0));
		nodos(s0.getNetwork(), "S 0 0;A 1000 0;B 2000 0;T 3000 0");
		enlaces(s0.getNetwork(), "SA S A 1000 10 3600 1 " + TODOS + ";AB A B 1000 10 3600 1 " + TODOS + ";BT B T 1000 10 3600 1 " + TODOS);
		agente(s0, "rojo", "car", "SA", "BT", 8 * 3600);
		agente(s0, "verde", "car", "SA", "BT", 8 * 3600 + 30);
		Traza t0 = correr(s0, null);
		// Con senal: ciclo 60 s, verde 0-30.
		Config c = cfg("M09con", 0);
		c.qsim().setUsingFastCapacityUpdate(false); // exigido por contrib signals: "Fast flow capacity update does not support signals"
		SignalsData d = datosSemaforo(c);
		Scenario s = ScenarioUtils.createScenario(c);
		vehiculos(s);
		nodos(s.getNetwork(), "S 0 0;A 1000 0;B 2000 0;T 3000 0");
		enlaces(s.getNetwork(), "SA S A 1000 10 3600 1 " + TODOS + ";AB A B 1000 10 3600 1 " + TODOS + ";BT B T 1000 10 3600 1 " + TODOS);
		s.addScenarioElement(SignalsData.ELEMENT_NAME, d);
		agente(s, "rojo", "car", "SA", "BT", 8 * 3600);
		agente(s, "verde", "car", "SA", "BT", 8 * 3600 + 30);
		Controler ct = new Controler(s);
		Signals.configure(ct);
		Traza t = new Traza();
		ct.addOverridingModule(new AbstractModule() {
			@Override
			public void install() {
				addEventHandlerBinding().toInstance(t);
			}
		});
		ct.run();
		double extraRojo = t.tt("rojo") - t0.tt("rojo");
		double extraVerde = t.tt("verde") - t0.tt("verde");
		boolean ok = t.cambiosSemaforo > 0 && extraRojo >= 10 && extraRojo <= 25 && Math.abs(extraVerde) <= 2;
		anota("M09", "Semaforo de contrib signals: plan fijo ciclo 60 s, verde 0-30", "qsim", "Llega en rojo: demora 10-25 s; llega en verde: sin demora", "demora rojo " + extraRojo + " s; verde " + extraVerde + " s; cambios de estado " + t.cambiosSemaforo, ok,
				"El mecanismo existe en MATSim 2026.0 si hay sistema, grupo y plan. Los 8.066 semaforos de V no tienen esos datos");
	}

	private static void m10Prioridad() {
		Scenario s0 = esc(cfg("M10sin", 0));
		nodos(s0.getNetwork(), "S 0 0;A 1000 0;B 2000 0;T 3000 0");
		enlaces(s0.getNetwork(), "SA S A 1000 10 3600 1 " + TODOS + ";AB A B 1000 10 3600 1 " + TODOS + ";BT B T 1000 10 3600 1 " + TODOS);
		agente(s0, "a", "car", "SA", "BT", 8 * 3600);
		Traza t0 = correr(s0, null);
		Scenario s = esc(cfg("M10con", 0));
		nodos(s.getNetwork(), "S 0 0;A 1000 0;B 2000 0;T 3000 0");
		enlaces(s.getNetwork(), "SA S A 1000 10 3600 1 " + TODOS + ";AB A B 1000 10 3600 1 " + TODOS + ";BT B T 1000 10 3600 1 " + TODOS);
		Node b = s.getNetwork().getNodes().get(Id.createNodeId("B"));
		b.getAttributes().putAttribute("familia_control", "prioridad");
		b.getAttributes().putAttribute("highway", "stop");
		agente(s, "a", "car", "SA", "BT", 8 * 3600);
		Traza t = correr(s, null);
		boolean sinEfecto = t.tt("a") == t0.tt("a");
		anota("M10", "Stop y ceda el paso como atributo de nodo", "qsim", "Requisito: el control tiene efecto operativo", "tt con etiqueta " + t.tt("a") + " s; sin etiqueta " + t0.tt("a") + " s", !sinEfecto,
				"Sin efecto: QSim no lee etiquetas. Mecanismo no implementado; no se inventa demora universal");
	}

	private static void m11QsimGiro() {
		Scenario s = esc(cfg("M11a_sin_guardia", 0));
		diamante(s.getNetwork(), TODOS);
		prohibir(s.getNetwork(), "SA", "car", "AB");
		agente(s, "ilegal", "car", "SA", "BT", 8 * 3600, "SA", "AB", "BT");
		Traza t = correr(s, null);
		boolean respetada = !t.ruta("ilegal", "car").contains("AB");
		anota("M11a", "QSim sin guardia frente a ruta precalculada con giro prohibido", "qsim", "Requisito: la simulacion impide el movimiento", "recorre " + t.ruta("ilegal", "car") + "; llega " + t.llegada.containsKey("ilegal"), respetada,
				"QSim 2026.0 no consulta DisallowedNextLinks. Solo el router impone giros; una ruta externa o manipulada los viola");
		Scenario s2 = esc(cfg("M11b_con_guardia", 0));
		diamante(s2.getNetwork(), TODOS);
		prohibir(s2.getNetwork(), "SA", "car", "AB");
		agente(s2, "ilegal", "car", "SA", "BT", 8 * 3600, "SA", "AB", "BT");
		agente(s2, "legal", "car", "SA", "BT", 8 * 3600, "SA", "AC", "CD", "DB", "BT");
		GuardiaGirosQSim g = new GuardiaGirosQSim(s2);
		Traza t2 = correr(s2, g);
		boolean ok = t2.atascados.contains("ilegal") && !t2.ruta("ilegal", "car").contains("AB") && g.abortosGiro.get() >= 1 && t2.llegada.containsKey("legal");
		anota("M11b", "Guardia en QSim: mismo caso", "qsim+guardia", "ilegal abortado sin entrar en AB; legal llega", "ilegal " + t2.ruta("ilegal", "car") + " atascado " + t2.atascados.contains("ilegal") + "; abortos " + g.abortosGiro.get() + "; legal llega " + t2.llegada.containsKey("legal"), ok, "Extension propia del experimento; visibiliza la violacion, no modela comportamiento");
		// Multienlace con guardia
		Scenario s3 = esc(cfg("M11c_guardia_multienlace", 0));
		Network n = s3.getNetwork();
		nodos(n, "S 0 0;X 0 500;A 1000 0;B 2000 0;T 3000 0;E 2000 -1000");
		enlaces(n, "SA S A 1000 10 3600 1 " + TODOS + ";XA X A 1000 10 3600 1 " + TODOS + ";AB A B 1000 10 3600 1 " + TODOS + ";BT B T 1000 10 3600 1 " + TODOS + ";BE B E 1000 10 3600 1 " + TODOS + ";ET E T 1000 10 3600 1 " + TODOS);
		prohibir(n, "SA", "car", "AB", "BT");
		agente(s3, "ilegal", "car", "SA", "BT", 8 * 3600, "SA", "AB", "BT");
		agente(s3, "otro", "car", "XA", "BT", 8 * 3600, "XA", "AB", "BT");
		GuardiaGirosQSim g3 = new GuardiaGirosQSim(s3);
		Traza t3 = correr(s3, g3);
		boolean ok3 = t3.atascados.contains("ilegal") && t3.llegada.containsKey("otro") && g3.abortosGiro.get() >= 1;
		anota("M11c", "Guardia con secuencia de varios enlaces", "qsim+guardia", "ilegal abortado en B; otro inicio pasa", "ilegal " + t3.ruta("ilegal", "car") + "; otro " + t3.ruta("otro", "car") + "; abortos " + g3.abortosGiro.get(), ok3, "La guardia conserva el prefijo recorrido");
	}

	private static void m12QsimModo() {
		Scenario s = esc(cfg("M12a_sin_guardia", 0));
		diamante(s.getNetwork(), "bus");
		agente(s, "ilegal", "car", "SA", "BT", 8 * 3600, "SA", "AB", "BT");
		Traza t = correr(s, null);
		boolean respetada = !t.ruta("ilegal", "car").contains("AB");
		anota("M12a", "QSim sin guardia frente a coche por enlace solo bus en ruta precalculada", "qsim", "Requisito: la simulacion impide el enlace", "recorre " + t.ruta("ilegal", "car") + "; llega " + t.llegada.containsKey("ilegal"), respetada, "Comprobacion de modo comentada en DefaultTurnAcceptanceLogic (MATSIM-533)");
		Scenario s2 = esc(cfg("M12b_con_guardia", 0));
		diamante(s2.getNetwork(), "bus");
		agente(s2, "ilegal", "car", "SA", "BT", 8 * 3600, "SA", "AB", "BT");
		GuardiaGirosQSim g = new GuardiaGirosQSim(s2);
		Traza t2 = correr(s2, g);
		boolean ok = t2.atascados.contains("ilegal") && g.abortosModo.get() >= 1 && !t2.ruta("ilegal", "car").contains("AB");
		anota("M12b", "Guardia en QSim: mismo caso", "qsim+guardia", "abortado sin entrar en AB", "recorre " + t2.ruta("ilegal", "car") + "; abortos modo " + g.abortosModo.get(), ok, "Extension propia del experimento");
		// Discontinuidad: comportamiento nativo
		Scenario s3 = esc(cfg("M12c_discontinua", 0));
		diamante(s3.getNetwork(), TODOS);
		agente(s3, "salto", "car", "SA", "BT", 8 * 3600, "SA", "CD", "BT");
		Traza t3 = correr(s3, null);
		boolean ok3 = t3.atascados.contains("salto") && !t3.llegada.containsKey("salto");
		anota("M12c", "Ruta discontinua en QSim nativo", "qsim", "Agente abortado", "atascado " + t3.atascados + "; ruta " + t3.ruta("salto", "car"), ok3, "La continuidad si la comprueba QSim");
	}

	private static void m13CaidaEnlaceCercano() {
		Scenario s = esc(cfg("M13", 0));
		diamante(s.getNetwork(), "bus");
		// Actividad de un coche en un enlace que no admite coche.
		Person a = agente(s, "a", "car", "AB", "BT", 8 * 3600);
		Traza t = correr(s, null);
		String inicioRuta = "(sin leg)";
		for (Object pe : a.getSelectedPlan().getPlanElements()) {
			if (pe instanceof Leg l && l.getRoute() != null) {
				inicioRuta = l.getRoute().getStartLinkId().toString();
			}
		}
		anota("M13", "Actividad en enlace no permitido para el modo", "router", "Requisito: no reubicar por cercania en silencio (ruta debe nacer en AB o fallar al enrutar)", "actividad en AB; ruta nace en " + inicioRuta + "; llega " + t.llegada.containsKey("a") + "; atascados " + t.atascados, inicioRuta.equals("AB"),
				"NetworkRoutingModule cae a NetworkUtils.getNearestLink sin avisar. Por eso la poblacion se valida antes de simular");
	}

	private static void m14Consistencia() {
		Config c = cfg("M14a_abort", 0);
		c.routing().setNetworkRouteConsistencyCheck(RoutingConfigGroup.NetworkRouteConsistencyCheck.abortOnInconsistency);
		Scenario s = esc(c);
		Network n = s.getNetwork();
		nodos(n, "S 0 0;A 1000 0;B 2000 0;P 8000 0;Q 9000 0");
		enlaces(n, "SA S A 1000 10 3600 1 " + TODOS + ";AB A B 1000 10 3600 1 " + TODOS + ";BA B A 1000 10 3600 1 " + TODOS + ";AS A S 1000 10 3600 1 " + TODOS + ";PQ P Q 1000 10 3600 1 " + TODOS);
		agente(s, "a", "car", "SA", "AB", 8 * 3600);
		String obs;
		boolean abortado = false;
		try {
			correr(s, null);
			obs = "sin error";
		} catch (RuntimeException e) {
			obs = resumen(e);
			abortado = obs.contains("unreachable");
		}
		Scenario s2 = esc(cfg("M14b_disable", 0));
		Network n2 = s2.getNetwork();
		nodos(n2, "S 0 0;A 1000 0;B 2000 0;P 8000 0;Q 9000 0");
		enlaces(n2, "SA S A 1000 10 3600 1 " + TODOS + ";AB A B 1000 10 3600 1 " + TODOS + ";BA B A 1000 10 3600 1 " + TODOS + ";AS A S 1000 10 3600 1 " + TODOS + ";PQ P Q 1000 10 3600 1 " + TODOS);
		agente(s2, "a", "car", "SA", "AB", 8 * 3600);
		Traza t2 = correr(s2, null);
		anota("M14", "Comprobacion de consistencia por defecto con componentes desconectados", "controler", "abortOnInconsistency aborta; disable permite ejecutar", "default: " + obs + " | disable llega " + t2.llegada.containsKey("a"), abortado && t2.llegada.containsKey("a"),
				"V tiene componentes: exige networkRouteConsistencyCheck=disable y filtrado previo de actividades");
	}

	private static void m15Capacidad() {
		Scenario s = esc(cfg("M15a", 0));
		Network n = s.getNetwork();
		nodos(n, "S 0 0;A 1000 0;B 2000 0;T 3000 0");
		enlaces(n, "SA S A 1000 10 36000 10 " + TODOS + ";AB A B 1000 10 360 1 " + TODOS + ";BT B T 1000 10 36000 10 " + TODOS);
		for (int i = 0; i < 60; i++) {
			agente(s, "a" + i, "car", "SA", "BT", 8 * 3600);
		}
		Traza t = correr(s, null);
		List<Double> sal = new ArrayList<>(t.salidasEnlace.getOrDefault("AB", List.of()));
		sal.sort(Double::compare);
		double headway = sal.size() > 1 ? (sal.get(sal.size() - 1) - sal.get(0)) / (sal.size() - 1) : Double.NaN;
		boolean ok = sal.size() == 60 && Math.abs(headway - 10) <= 0.5 && t.atascados.isEmpty();
		anota("M15a", "Cuello de botella: capacidad 360 veh/h en un enlace", "qsim", "60 salidas, intervalo medio 10 s (+-0,5)", "salidas " + sal.size() + "; intervalo " + headway + " s; atascados " + t.atascados.size(), ok, "La capacidad limita el flujo");
		// Almacenamiento: MATSim eleva la capacidad de almacenamiento hasta la ocupacion en flujo libre (velocidad x flujo),
		// por lo que el enlace de prueba necesita flujo moderado (1 veh/s) para que mande el tamano fisico.
		Scenario s2 = esc(cfg("M15b", 0));
		Network n2 = s2.getNetwork();
		nodos(n2, "S 0 0;A 1000 0;B 1075 0;C 1150 0;T 2150 0");
		enlaces(n2, "SA S A 1000 10 36000 10 " + TODOS + ";AB A B 75 10 3600 1 " + TODOS + ";BC B C 75 10 360 1 " + TODOS + ";CT C T 1000 10 36000 10 " + TODOS);
		for (int i = 0; i < 40; i++) {
			agente(s2, "a" + i, "car", "SA", "CT", 8 * 3600);
		}
		Traza t2 = correr(s2, null);
		int ocupAB = t2.ocupMax.getOrDefault("AB", 0);
		int ocupBC = t2.ocupMax.getOrDefault("BC", 0);
		boolean ok2 = ocupAB <= 11 && ocupAB >= 9 && ocupBC <= 11 && ocupBC >= 9 && t2.llegada.size() == 40 && t2.atascados.isEmpty();
		anota("M15b", "Almacenamiento y rebose: dos enlaces de 75 m y un carril (10 veh a 7,5 m/veh) tras cuello de 360 veh/h", "qsim", "Ocupacion maxima de AB y BC entre 9 y 11 veh; todos llegan", "ocupacion max AB " + ocupAB + " BC " + ocupBC + "; llegan " + t2.llegada.size() + "; atascados " + t2.atascados.size(), ok2, "La cola queda limitada por almacenamiento y rebosa aguas arriba");
	}

	private static void m16Discretizacion() {
		Scenario s = esc(cfg("M16a", 0));
		Network n = s.getNetwork();
		nodos(n, "S 0 0;A 100 0;B 1100 0;T 1200 0");
		enlaces(n, "SA S A 100 10 3600 1 " + TODOS + ";AB A B 1000 10 3600 1 " + TODOS + ";BT B T 100 10 3600 1 " + TODOS);
		agente(s, "a", "car", "SA", "BT", 8 * 3600);
		Traza t = correr(s, null);
		Scenario s2 = esc(cfg("M16b", 0));
		Network n2 = s2.getNetwork();
		StringBuilder nd = new StringBuilder("S 0 0;A 100 0;T 1200 0;B 1100 0");
		for (int i = 1; i < 10; i++) {
			nd.append(";P").append(i).append(" ").append(100 + i * 100).append(" 0");
		}
		nodos(n2, nd.toString());
		StringBuilder lk = new StringBuilder("SA S A 100 10 3600 1 " + TODOS + ";BT B T 100 10 3600 1 " + TODOS);
		String prev = "A";
		for (int i = 1; i <= 10; i++) {
			String sig = i == 10 ? "B" : "P" + i;
			lk.append(";L").append(i).append(" ").append(prev).append(" ").append(sig).append(" 100 10 3600 1 ").append(TODOS);
			prev = sig;
		}
		enlaces(n2, lk.toString());
		agente(s2, "a", "car", "SA", "BT", 8 * 3600);
		Traza t2 = correr(s2, null);
		double extra = t2.tt("a") - t.tt("a");
		anota("M16", "Anclajes de grado dos: mismo tramo de 1000 m en 1 enlace frente a 10", "qsim", "Requisito: partir un enlace no altera el tiempo (0 s)", "1 enlace " + t.tt("a") + " s; 10 enlaces " + t2.tt("a") + " s; diferencia " + extra + " s", extra == 0,
				"Cada enlace anade redondeo de paso temporal: del orden de 1 s por nodo intermedio. Inventario, cruces y demas anclajes introducen una penalizacion espuria");
	}

	private static void m17ServicioBus() {
		Config c = cfg("M17", 0);
		c.transit().setUseTransit(true);
		c.transit().setTransitModes(Set.of("pt"));
		Scenario s = esc(c);
		Network n = s.getNetwork();
		nodos(n, "S 0 0;A 1000 0;B 2000 0;C 3000 0;T 4000 0");
		enlaces(n, "SA S A 1000 10 3600 1 " + TODOS + ";AB A B 1000 10 3600 1 " + TODOS + ";BC B C 1000 10 3600 1 " + TODOS + ";CT C T 1000 10 3600 1 " + TODOS + ";BA B A 1000 10 3600 1 " + TODOS);
		TransitSchedule sch = s.getTransitSchedule();
		TransitScheduleFactory f = sch.getFactory();
		TransitStopFacility p1 = f.createTransitStopFacility(Id.create("p1", TransitStopFacility.class), new Coord(1900, 0), false);
		p1.setLinkId(Id.createLinkId("AB"));
		TransitStopFacility p2 = f.createTransitStopFacility(Id.create("p2", TransitStopFacility.class), new Coord(3900, 0), false);
		p2.setLinkId(Id.createLinkId("CT"));
		sch.addStopFacility(p1);
		sch.addStopFacility(p2);
		TransitLine linea = f.createTransitLine(Id.create("L1", TransitLine.class));
		List<TransitRouteStop> paradas = List.of(f.createTransitRouteStop(p1, 0, 0), f.createTransitRouteStop(p2, 300, 300));
		TransitRoute ruta = f.createTransitRoute(Id.create("R1", TransitRoute.class), RouteUtils.createLinkNetworkRouteImpl(Id.createLinkId("AB"), List.of(Id.createLinkId("BC")), Id.createLinkId("CT")), paradas, "bus");
		Departure dep = f.createDeparture(Id.create("d1", Departure.class), 8 * 3600 + 600);
		Id<Vehicle> vid = Id.createVehicleId("tv1");
		dep.setVehicleId(vid);
		ruta.addDeparture(dep);
		linea.addRoute(ruta);
		sch.addTransitLine(linea);
		VehicleType tb = VehicleUtils.createVehicleType(Id.create("bus_servicio", VehicleType.class));
		tb.setNetworkMode("bus");
		tb.getCapacity().setSeats(40);
		tb.getCapacity().setStandingRoom(20);
		tb.setMaximumVelocity(100 / 3.6);
		tb.setPcuEquivalents(2.5);
		s.getTransitVehicles().addVehicleType(tb);
		s.getTransitVehicles().addVehicle(VehicleUtils.createVehicle(vid, tb));
		Person a = agente(s, "pasajero", "pt", "AB", "CT", 8 * 3600);
		TransitScheduleValidator.ValidationResult v = TransitScheduleValidator.validateAll(sch, n);
		c.routing().setNetworkModes(MODOS);
		GuardiaGirosQSim g = new GuardiaGirosQSim(s);
		Traza t = correr(s, g);
		boolean ok = v.isValid() && t.conductoresPt == 1 && t.paradas.equals(List.of("p1", "p2")) && t.subidas.stream().anyMatch(x -> x.startsWith("pasajero@tv1")) && t.bajadas.stream().anyMatch(x -> x.startsWith("pasajero@tv1")) && g.abortosModo.get() == 0;
		anota("M17a", "Servicio sintetico de bus sobre enlaces dirigidos", "router+qsim+pt", "Horario valido; paradas p1,p2 en orden; la persona sube y baja del mismo vehiculo", "valido " + v.isValid() + "; paradas " + t.paradas + "; subidas " + t.subidas + "; bajadas " + t.bajadas + "; abortos " + g.abortosModo.get(), ok, "Acceso a pie teletransportado: la prueba cubre vehiculo y parada, no la red P");
		// Negativa: parada en el enlace de sentido contrario
		Config c2 = ConfigUtils.createConfig();
		c2.transit().setUseTransit(true);
		Scenario s2 = ScenarioUtils.createScenario(c2);
		Network n2 = s2.getNetwork();
		nodos(n2, "S 0 0;A 1000 0;B 2000 0;C 3000 0;T 4000 0");
		enlaces(n2, "AB A B 1000 10 3600 1 bus;BC B C 1000 10 3600 1 bus;CT C T 1000 10 3600 1 bus;BA B A 1000 10 3600 1 bus");
		TransitSchedule sc2 = s2.getTransitSchedule();
		TransitScheduleFactory f2 = sc2.getFactory();
		TransitStopFacility q1 = f2.createTransitStopFacility(Id.create("q1", TransitStopFacility.class), new Coord(1900, 0), false);
		q1.setLinkId(Id.createLinkId("BA"));
		TransitStopFacility q2 = f2.createTransitStopFacility(Id.create("q2", TransitStopFacility.class), new Coord(3900, 0), false);
		q2.setLinkId(Id.createLinkId("CT"));
		sc2.addStopFacility(q1);
		sc2.addStopFacility(q2);
		TransitLine l2 = f2.createTransitLine(Id.create("L2", TransitLine.class));
		TransitRoute r2 = f2.createTransitRoute(Id.create("R2", TransitRoute.class), RouteUtils.createLinkNetworkRouteImpl(Id.createLinkId("AB"), List.of(Id.createLinkId("BC")), Id.createLinkId("CT")), List.of(f2.createTransitRouteStop(q1, 0, 0), f2.createTransitRouteStop(q2, 300, 300)), "bus");
		l2.addRoute(r2);
		sc2.addTransitLine(l2);
		TransitScheduleValidator.ValidationResult v2 = TransitScheduleValidator.validateAll(sc2, n2);
		anota("M17b", "Negativa: parada en el enlace de sentido contrario al recorrido", "validador pt", "El validador la rechaza", "valido " + v2.isValid() + "; errores " + v2.getErrors().size(), !v2.isValid(), "Lado y sentido de parada detectables por enlace dirigido");
	}

	private static void m18ConductorPasajero() {
		Scenario s = esc(cfg("M18", 0));
		diamante(s.getNetwork(), TODOS);
		agente(s, "conductor", "car", "SA", "BT", 8 * 3600);
		agente(s, "pasajero", "ride", "SA", "BT", 8 * 3600);
		s.getConfig().scoring().getOrCreateModeParams("ride");
		Traza t = correr(s, null);
		boolean ok = t.vehiculosTrafico.equals(Set.of("conductor")) && t.llegada.containsKey("pasajero");
		anota("M18", "Conductor y pasajero del mismo viaje", "qsim", "Solo un vehiculo en la red; el pasajero no conduce otro", "vehiculos en trafico " + t.vehiculosTrafico + "; pasajero llega " + t.llegada.containsKey("pasajero"), ok,
				"ride se teletransporta: evita el vehiculo extra pero no comparte vehiculo ni prueba V. La demanda de pasajero se excluye de las pruebas sobre V");
	}

	private static void m19TipoVehiculo() {
		Scenario s = esc(cfg("M19", 0));
		Network n = s.getNetwork();
		nodos(n, "S 0 0;A 100 0;B 3433 0;T 3533 0");
		enlaces(n, "SA S A 100 33.334 3600 1 " + TODOS + ";AB A B 3333 33.334 3600 1 " + TODOS + ";BT B T 100 33.334 3600 1 " + TODOS);
		agente(s, "c", "car", "SA", "BT", 8 * 3600);
		agente(s, "b", "bus", "SA", "BT", 9 * 3600);
		agente(s, "m", "motorcycle", "SA", "BT", 10 * 3600);
		Traza t = correr(s, null);
		double dif = t.tt("b") - t.tt("c");
		boolean ok = dif >= 15 && dif <= 30 && Math.abs(t.tt("m") - t.tt("c")) <= 1;
		anota("M19", "Modo de red y tipo de vehiculo: velocidad maxima de bus 100 km/h en enlace de 120 km/h", "qsim", "bus 15-30 s mas lento; moto como coche", "tt coche " + t.tt("c") + "; bus " + t.tt("b") + "; moto " + t.tt("m"), ok, "Modo de red, tipo y modo de viaje son distintos y se aplican");
	}

	private static void m20Replanificacion() {
		Config c = cfg("M20", 15);
		c.replanning().clearStrategySettings();
		c.replanning().addStrategySettings(new ReplanningConfigGroup.StrategySettings().setStrategyName("ChangeExpBeta").setWeight(0.7));
		c.replanning().addStrategySettings(new ReplanningConfigGroup.StrategySettings().setStrategyName("ReRoute").setWeight(0.3));
		Scenario s = esc(c);
		Network n = s.getNetwork();
		nodos(n, "S 0 0;A 1000 0;B 2000 0;T 3000 0;C 1000 1000;Q 1500 300");
		// Directo AB con poca capacidad; rodeo AC-CB; atajo AQ-QB aun mas corto pero prohibido desde SA.
		enlaces(n, "SA S A 1000 10 36000 10 " + TODOS + ";AB A B 1000 10 360 1 " + TODOS + ";BT B T 1000 10 36000 10 " + TODOS + ";AC A C 1200 10 36000 10 " + TODOS + ";CB C B 1200 10 36000 10 " + TODOS + ";AQ A Q 300 10 36000 10 " + TODOS + ";QB Q B 300 10 36000 10 " + TODOS);
		prohibir(n, "SA", "car", "AQ");
		for (int i = 0; i < 120; i++) {
			agente(s, "a" + i, "car", "SA", "BT", 8 * 3600);
		}
		GuardiaGirosQSim g = new GuardiaGirosQSim(s);
		Traza t = correr(s, g);
		long directo = t.rutas.values().stream().filter(r -> r.contains("AB")).count();
		long rodeo = t.rutas.values().stream().filter(r -> r.contains("AC")).count();
		long prohibido = t.rutas.values().stream().filter(r -> r.contains("AQ")).count();
		boolean ok = rodeo > 0 && prohibido == 0 && g.abortosGiro.get() == 0 && t.llegada.size() == 120;
		anota("M20", "Replanificacion con ReRoute y congestion: desvia y sigue respetando el giro", "router+qsim+replanning", "En la ultima iteracion hay rodeo > 0 y ninguno usa AQ", "directo " + directo + "; rodeo " + rodeo + "; prohibido " + prohibido + "; llegan " + t.llegada.size(), ok, "El router de replanificacion mantiene las restricciones");
	}

	/**
	 * Acceso finalista: el enlace del recinto admite el modo, pero cruzarlo cuesta una penalizacion alta. Prototipo de router:
	 * destination/customers/delivery no prohiben llegar, si atajar. El coste del primer y el ultimo enlace no cuenta en MATSim.
	 */
	private static void m21AccesoFinalista() {
		Scenario s = esc(cfg("M21", 0));
		Network n = s.getNetwork();
		nodos(n, "S 0 0;A 1000 0;B 2000 0;T 3000 0;C 1000 1000;D 2000 1000");
		enlaces(n, "SA S A 1000 10 3600 1 " + TODOS + ";AB A B 1000 10 3600 1 " + TODOS + ";BT B T 1000 10 3600 1 " + TODOS + ";BA B A 1000 10 3600 1 " + TODOS + ";AC A C 2000 10 3600 1 " + TODOS + ";CD C D 2000 10 3600 1 " + TODOS + ";DB D B 2000 10 3600 1 " + TODOS);
		// El recinto es AB y BA. Cruzarlo ahorra tiempo; llegar a un destino dentro exige entrar.
		for (String l : List.of("AB", "BA")) {
			n.getLinks().get(Id.createLinkId(l)).getAttributes().putAttribute("acceso_final", 1);
		}
		agente(s, "paso", "car", "SA", "BT", 8 * 3600);
		agente(s, "destino", "car", "SA", "AB", 8 * 3600);
		Controler c = new Controler(s);
		Traza t = new Traza();
		c.addOverridingModule(new AbstractModule() {
			@Override
			public void install() {
				addEventHandlerBinding().toInstance(t);
				addTravelDisutilityFactoryBinding("car").toInstance(new TravelDisutilityFactory() {
					@Override
					public TravelDisutility createTravelDisutility(TravelTime tt) {
						return new TravelDisutility() {
							private double extra(Link l) {
								return l.getAttributes().getAttribute("acceso_final") != null ? 3600.0 : 0.0;
							}

							@Override
							public double getLinkTravelDisutility(Link l, double time, Person p, Vehicle v) {
								return tt.getLinkTravelTime(l, time, p, v) + extra(l);
							}

							@Override
							public double getLinkMinimumTravelDisutility(Link l) {
								return l.getLength() / l.getFreespeed() + extra(l);
							}
						};
					}
				});
			}
		});
		c.run();
		boolean ok = t.ruta("paso", "car").equals(List.of("SA", "AC", "CD", "DB", "BT")) && t.ruta("destino", "car").equals(List.of("SA", "AB")) && t.llegada.containsKey("destino");
		anota("M21", "Acceso finalista: penalizar paso, permitir destino", "router (prototipo)", "paso rodea el recinto; destino entra", "paso " + t.ruta("paso", "car") + "; destino " + t.ruta("destino", "car"), ok,
				"Prototipo por coste, no prohibicion: QSim no lo impone y no se aplica a V. Con recinto de varios enlaces, los interiores pagan penalizacion pero siguen siendo alcanzables");
	}
}
