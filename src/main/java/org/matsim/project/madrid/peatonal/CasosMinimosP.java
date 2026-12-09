package org.matsim.project.madrid.peatonal;

import ch.sbb.matsim.config.SwissRailRaptorConfigGroup;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.events.Event;
import org.matsim.api.core.v01.events.LinkEnterEvent;
import org.matsim.api.core.v01.events.PersonArrivalEvent;
import org.matsim.api.core.v01.events.PersonDepartureEvent;
import org.matsim.api.core.v01.events.PersonStuckEvent;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.api.core.v01.population.PlanElement;
import org.matsim.api.core.v01.population.Population;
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
import org.matsim.core.events.handler.BasicEventHandler;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.network.turnRestrictions.DisallowedNextLinks;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.population.routes.RouteUtils;
import org.matsim.core.router.TripStructureUtils;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.project.madrid.verificacionv.GuardiaGirosQSim;
import org.matsim.pt.routes.TransitPassengerRoute;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitScheduleFactory;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;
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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Casos minimos de la fase P en MATSim 2026.0 (mecanismo artificial, demostracion_sintetica).
 *
 * Red de juguete. V: calle principal y = 0 de x = 0 a 3000 y calle transversal x = 1000 hacia el norte. P: una acera a
 * cada lado (y = +8 y y = -8), pasos de peatones solo en x = 0 y x = 1250, calle peatonal PH hacia el norte en x = 500
 * y aceras de la transversal. Las paradas van en su acera con ancla y apoyo, como las escribe p04_conectar.py.
 *
 *  P1 andar por P, modulo propio: ruta por aceras y paso, no por la linea recta ni por V; QSim no lo simula.
 *  P2 andar por P, via nativa (walk en networkModes, fuera de mainMode, accessEgressModeToLink): informativo.
 *  P3 transporte publico: acceso y salida por P; la parada del otro lado de la calle obliga a cruzar por el paso.
 *  P4 transbordo por P entre dos paradas a 89 m en linea recta y 610 m andando.
 *  P5 viaje entero a pie decidido con el tiempo por P.
 *  P6 acceso a pie al coche aparcado (accessEgressModeToLink) desde una calle peatonal.
 *  P7 el «transbordo» que SwissRailRaptor intercala junto al acceso se funde en un acceso directo a la parada de subida.
 *  G1 guardia: secuencia prohibida completada entre dos viajes del mismo coche (caso de T10, ola 4).
 *
 * Los casos de P v2 (solo destino, tope, sin tramo recto, esperas, radio 0 y acceso por P) estan en CasosMinimosPv2 y se
 * ejecutan a continuacion; aqui el modulo se construye con las opciones de P v1 (regresion).
 *
 * Uso: CasosMinimosP dirSalida   ->  dirSalida/resultados_minimos_P.json
 */
public final class CasosMinimosP {

	static final List<String> RES = new ArrayList<>();
	static Path salida;
	static final double V = 1.34;

	private CasosMinimosP() {
	}

	public static void main(String[] a) throws IOException {
		salida = Path.of(a[0]);
		Files.createDirectories(salida);
		Locale.setDefault(Locale.ROOT);
		p1();
		p2Nativa();
		p3p4p5();
		p6Coche();
		p7Fusion();
		g1Guardia();
		CasosMinimosPv2.todos();
		Files.writeString(salida.resolve("resultados_minimos_P.json"), "[\n" + String.join(",\n", RES) + "\n]\n", StandardCharsets.UTF_8);
		System.out.println(String.join("\n", RES));
	}

	static void anota(String id, String que, String esperado, String observado, boolean ok) {
		RES.add("{\"id\":\"" + id + "\",\"que\":\"" + q(que) + "\",\"esperado\":\"" + q(esperado) + "\",\"observado\":\"" + q(observado) + "\",\"superado\":" + ok + "}");
	}

	static String q(String s) {
		// sin barras, comillas ni caracteres de control (tabuladores incluidos): el archivo debe ser JSON valido
		return s.replace("\\", "/").replace("\"", "'").replaceAll("\\p{Cntrl}", " ");
	}

	// ------------------------------------------------------------------ configuracion y red

	static Config cfg(String caso, boolean nativa, RoutingConfigGroup.AccessEgressType acceso) {
		Config c = ConfigUtils.createConfig();
		c.controller().setOutputDirectory(salida.resolve(caso).toString());
		c.controller().setOverwriteFileSetting(OutputDirectoryHierarchy.OverwriteFileSetting.deleteDirectoryIfExists);
		c.controller().setFirstIteration(0);
		c.controller().setLastIteration(0);
		c.controller().setCreateGraphsInterval(0);
		c.controller().setWriteTripsInterval(1);
		c.controller().setLegHistogramInterval(0);
		c.controller().setLegDurationsInterval(0);
		c.controller().setWriteEventsInterval(1);
		c.controller().setWritePlansInterval(1);
		c.controller().setCompressionType(ControllerConfigGroup.CompressionType.gzip);
		c.global().setCoordinateSystem("EPSG:25830");
		c.global().setRandomSeed(4711);
		c.global().setNumberOfThreads(1);
		c.qsim().setNumberOfThreads(1);
		c.qsim().setMainModes(List.of("car", "bus"));
		c.qsim().setVehiclesSource(QSimConfigGroup.VehiclesSource.modeVehicleTypesFromVehiclesData);
		c.qsim().setStartTime(0);
		c.qsim().setEndTime(30 * 3600);
		c.routing().setNetworkModes(nativa ? List.of("car", "bus", "walk") : List.of("car", "bus"));
		c.routing().setAccessEgressType(acceso);
		c.routing().setNetworkRouteConsistencyCheck(RoutingConfigGroup.NetworkRouteConsistencyCheck.disable);
		c.routing().clearTeleportedModeParams();
		if (nativa) {
			c.routing().addTeleportedModeParams(new RoutingConfigGroup.TeleportedModeParams("non_network_walk").setTeleportedModeSpeed(V).setBeelineDistanceFactor(1.0));
		} else {
			c.routing().addTeleportedModeParams(new RoutingConfigGroup.TeleportedModeParams("walk").setTeleportedModeSpeed(V).setBeelineDistanceFactor(1.3));
		}
		c.travelTimeCalculator().setAnalyzedModes(new HashSet<>(List.of("car", "bus")));
		c.travelTimeCalculator().setSeparateModes(true);
		for (String t : List.of("h", "w", "s")) {
			c.scoring().addActivityParams(new ScoringConfigGroup.ActivityParams(t).setTypicalDuration(8 * 3600));
		}
		for (String m : List.of("car", "bus", "pt", "walk", "non_network_walk")) {
			c.scoring().getOrCreateModeParams(m);
		}
		c.replanning().addStrategySettings(new ReplanningConfigGroup.StrategySettings().setStrategyName("ChangeExpBeta").setWeight(1.0));
		return c;
	}

	static void conTp(Config c) {
		c.transit().setUseTransit(true);
		c.transit().setTransitModes(Set.of("pt"));
		c.transitRouter().setDirectWalkFactor(1.0e6);
		SwissRailRaptorConfigGroup srr = ConfigUtils.addOrGetModule(c, SwissRailRaptorConfigGroup.class);
		srr.setUseIntermodalAccessEgress(true);
		srr.addIntermodalAccessEgress(new SwissRailRaptorConfigGroup.IntermodalAccessEgressParameterSet().setMode("walk").setInitialSearchRadius(1000).setMaxRadius(100000).setSearchExtensionRadius(200));
	}

	static void nodo(Network n, String id, double x, double y) {
		n.addNode(n.getFactory().createNode(Id.createNodeId(id), new Coord(x, y)));
	}

	static void enlace(Network n, String id, String de, String a, double lon, double v, String modos) {
		Link l = n.getFactory().createLink(Id.createLinkId(id), n.getNodes().get(Id.createNodeId(de)), n.getNodes().get(Id.createNodeId(a)));
		l.setLength(lon);
		l.setFreespeed(v);
		l.setCapacity(1800);
		l.setNumberOfLanes(1);
		l.setAllowedModes(new HashSet<>(Arrays.asList(modos.split(","))));
		n.addLink(l);
	}

	/** tramo de P en los dos sentidos: id_f y id_b */
	static void tramoP(Network n, String id, String de, String a, double lon) {
		enlace(n, id + "_f", de, a, lon, V, "walk");
		enlace(n, id + "_b", a, de, lon, V, "walk");
	}

	static Scenario escenario(Config c) {
		Scenario s = ScenarioUtils.createScenario(c);
		for (String m : c.routing().getNetworkModes()) {
			VehicleType t = VehicleUtils.createVehicleType(Id.create(m, VehicleType.class));
			t.setNetworkMode(m);
			t.setMaximumVelocity(m.equals("walk") ? V : 30);
			s.getVehicles().addVehicleType(t);
		}
		Network n = s.getNetwork();
		// V: calle principal (13 nodos cada 250 m) y transversal hacia el norte desde x = 1000
		for (int i = 0; i <= 12; i++) {
			nodo(n, "v" + i, 250.0 * i, 0);
		}
		for (int i = 0; i < 12; i++) {
			enlace(n, "VE" + i, "v" + i, "v" + (i + 1), 250, 13.9, "car,bus");      // hacia el este
			enlace(n, "VO" + i, "v" + (i + 1), "v" + i, 250, 13.9, "car,bus");      // hacia el oeste
		}
		nodo(n, "u1", 1000, 750);
		nodo(n, "u2", 1000, 1500);
		enlace(n, "VN0", "v4", "u1", 750, 13.9, "car,bus");
		enlace(n, "VN1", "u1", "u2", 750, 13.9, "car,bus");
		enlace(n, "VS1", "u2", "u1", 750, 13.9, "car,bus");
		enlace(n, "VS0", "u1", "v4", 750, 13.9, "car,bus");
		// P: aceras norte (n) y sur (s) de la calle principal
		for (int i = 0; i <= 12; i++) {
			nodo(n, "s" + i, 250.0 * i, -8);
			if (i != 4) {
				nodo(n, "n" + i, 250.0 * i, 8);
			}
		}
		nodo(n, "n4w", 992, 8);
		nodo(n, "n4e", 1008, 8);
		for (int i = 0; i < 12; i++) {
			tramoP(n, "PS" + i, "s" + i, "s" + (i + 1), 250);
			if (i == 3) {
				tramoP(n, "PN3", "n3", "n4w", 242);
			} else if (i == 4) {
				tramoP(n, "PN4", "n4e", "n5", 242);
			} else {
				tramoP(n, "PN" + i, "n" + i, "n" + (i + 1), 250);
			}
		}
		tramoP(n, "PX0", "s0", "n0", 16);          // paso de peatones en x = 0
		tramoP(n, "PX5", "s5", "n5", 16);          // paso de peatones en x = 1250
		tramoP(n, "PXN", "n4w", "n4e", 16);        // paso sobre la boca de la transversal
		nodo(n, "h", 500, 300);
		tramoP(n, "PH", "n2", "h", 292);           // calle peatonal
		nodo(n, "te1", 1008, 1500);
		nodo(n, "tw1", 992, 1500);
		tramoP(n, "PTE", "n4e", "te1", 1492);      // acera este de la transversal
		tramoP(n, "PTW", "n4w", "tw1", 1492);      // acera oeste
		return s;
	}

	/** ancla y apoyo de una parada, como en p04: apoyo->ancla (0,3 m) y apoyo<->nodo de la acera */
	static void ancla(Scenario s, ConectoresDef def, String parada, double x, double y, String nodoAcera, double dist) {
		Network n = s.getNetwork();
		double ya = y;
		nodo(n, "Pa_" + parada, x, ya);
		nodo(n, "Pb_" + parada, x, ya + 0.3 * Math.signum(n.getNodes().get(Id.createNodeId(nodoAcera)).getCoord().getY() - ya + 1e-9));
		tramoP(n, "Pc_" + parada + "_0", "Pb_" + parada, "Pa_" + parada, 0.3);
		tramoP(n, "Pc_" + parada + "_A", "Pb_" + parada, nodoAcera, Math.max(0.3, dist - 0.3));
		def.paradas.put(parada, "Pc_" + parada + "_0_f");
	}

	static final class ConectoresDef {
		final Map<String, String> paradas = new HashMap<>();
		final Map<String, String> vAP = new HashMap<>();
	}

	static ConectoresDef tablaV() {
		ConectoresDef d = new ConectoresDef();
		for (int i = 0; i < 12; i++) {
			d.vAP.put("VE" + i, "PS" + i + "_f");      // sentido este: acera derecha = sur
			d.vAP.put("VO" + i, "PN" + i + "_f");      // sentido oeste: acera derecha = norte
		}
		d.vAP.put("VN0", "PTE_f");
		d.vAP.put("VN1", "PTE_f");
		d.vAP.put("VS0", "PTW_f");
		d.vAP.put("VS1", "PTW_f");
		return d;
	}

	static ModuloP modulo(Scenario s, ConectoresDef d) {
		GrafoP g = new GrafoP(s.getNetwork());
		ConectoresP c = new ConectoresP(g);
		d.vAP.forEach((v, p) -> c.ponerEnlaceV(Id.createLinkId(v), Id.createLinkId(p)));
		d.paradas.forEach((par, p) -> c.ponerParada(par, Id.createLinkId(p)));
		ModuloP m = new ModuloP(g, c, V, ModuloP.Opciones.comoPv1());
		if (s.getConfig().transit().isUseTransit()) {
			m.resumenTransbordos = m.cargarTransbordos(s.getTransitSchedule(), s.getConfig().transitRouter().getMaxBeelineWalkConnectionDistance());
		}
		return m;
	}

	static Person persona(Scenario s, String id, String modo, String enlaceDe, double x0, double y0, String enlaceA, double x1, double y1, double hora) {
		Population p = s.getPopulation();
		Person a = p.getFactory().createPerson(Id.createPersonId(id));
		Plan plan = p.getFactory().createPlan();
		Activity h = p.getFactory().createActivityFromLinkId("h", Id.createLinkId(enlaceDe));
		h.setCoord(new Coord(x0, y0));
		h.setEndTime(hora);
		plan.addActivity(h);
		Leg leg = p.getFactory().createLeg(modo);
		TripStructureUtils.setRoutingMode(leg, modo);
		plan.addLeg(leg);
		Activity w = p.getFactory().createActivityFromLinkId("w", Id.createLinkId(enlaceA));
		w.setCoord(new Coord(x1, y1));
		plan.addActivity(w);
		a.addPlan(plan);
		a.setSelectedPlan(plan);
		a.getAttributes().putAttribute("demostracion_sintetica", Boolean.TRUE);
		p.addPerson(a);
		return a;
	}

	/** eventos: salidas y llegadas por persona y modo, y entradas de enlace por vehiculo */
	static final class Traza implements BasicEventHandler {
		final Map<String, List<String>> tramos = new HashMap<>();
		final Map<String, List<String>> enlacesVeh = new HashMap<>();
		final Map<String, Double> ultimaSalida = new HashMap<>();
		final List<String> atascados = new ArrayList<>();

		@Override
		public void handleEvent(Event e) {
			if (e instanceof PersonDepartureEvent d) {
				ultimaSalida.put(d.getPersonId().toString(), d.getTime());
			} else if (e instanceof PersonArrivalEvent a) {
				double t0 = ultimaSalida.getOrDefault(a.getPersonId().toString(), Double.NaN);
				tramos.computeIfAbsent(a.getPersonId().toString(), x -> new ArrayList<>()).add(a.getLegMode() + ":" + (int) (a.getTime() - t0));
			} else if (e instanceof LinkEnterEvent l) {
				enlacesVeh.computeIfAbsent(l.getVehicleId().toString(), x -> new ArrayList<>()).add(l.getLinkId().toString());
			} else if (e instanceof PersonStuckEvent st) {
				atascados.add(st.getPersonId().toString());
			}
		}
	}

	static Traza correr(Scenario s, ModuloP m, GuardiaGirosQSim g) {
		Controler c = new Controler(s);
		Traza t = new Traza();
		c.addOverridingModule(new AbstractModule() {
			@Override
			public void install() {
				addEventHandlerBinding().toInstance(t);
			}
		});
		if (m != null) {
			c.addOverridingModule(m);
		}
		if (g != null) {
			GuardiaGirosQSim.instalar(c, s, g);
		}
		c.run();
		return t;
	}

	static List<Leg> tramos(Person p) {
		List<Leg> o = new ArrayList<>();
		for (PlanElement pe : p.getSelectedPlan().getPlanElements()) {
			if (pe instanceof Leg l) {
				o.add(l);
			}
		}
		return o;
	}

	static String desc(Leg l) {
		if (l.getRoute() == null) {
			return "(sin ruta)";
		}
		if (l.getRoute() instanceof NetworkRoute nr) {
			StringBuilder sb = new StringBuilder(nr.getStartLinkId().toString());
			nr.getLinkIds().forEach(x -> sb.append(' ').append(x));
			return sb.append(' ').append(nr.getEndLinkId()).toString();
		}
		return String.valueOf(l.getRoute().getRouteDescription());
	}

	static boolean soloP(String descripcion) {
		if (descripcion == null || descripcion.isBlank() || descripcion.equals("null")) {
			return false;
		}
		for (String x : descripcion.trim().split(" ")) {
			if (!x.startsWith("P")) {
				return false;
			}
		}
		return true;
	}

	static String resumen(Person p) {
		StringBuilder sb = new StringBuilder();
		for (Leg l : tramos(p)) {
			sb.append('[').append(l.getMode()).append(' ').append(Math.round(l.getRoute() == null ? -1 : l.getRoute().getDistance())).append(" m ")
					.append(Math.round(l.getTravelTime().orElse(-1))).append(" s").append(l.getRoute() instanceof TransitPassengerRoute ? "" : " | " + desc(l)).append("] ");
		}
		return sb.toString().trim();
	}

	// ------------------------------------------------------------------ casos

	static void p1() {
		Config c = cfg("P1", false, RoutingConfigGroup.AccessEgressType.none);
		Scenario s = escenario(c);
		// de la acera sur (enlace VE0, sentido este) a la acera norte (enlace VO3, sentido oeste): hay que cruzar por un paso
		Person a = persona(s, "p1", "walk", "VE0", 125, 0, "VO3", 875, 0, 8 * 3600);
		Traza t = correr(s, modulo(s, tablaV()), null);
		Leg l = tramos(a).get(0);
		double d = l.getRoute().getDistance();
		// por el paso de x = 0: 125 + 16 + 875 = 1016; por el de x = 1250: 1125 + 16 + 367 = 1508. Mas dos conectores de 8 m.
		boolean ok = tramos(a).size() == 1 && soloP(desc(l)) && Math.abs(d - 1032) < 2 && Math.abs(l.getTravelTime().seconds() - Math.ceil(1032 / V)) < 2
				&& desc(l).contains("PX0") && t.tramos.get("p1").equals(List.of("walk:" + (int) Math.ceil(1032 / V))) && t.enlacesVeh.isEmpty() && t.atascados.isEmpty();
		anota("P1", "andar por P con el modulo propio: por aceras y paso, no en linea recta (750 m) ni por V; no simulado en la cola",
				"1 tramo walk de 1032 m y 771 s por PS0, PX0 y PN0-PN3; ningun evento de enlace", resumen(a) + " eventos=" + t.tramos.get("p1") + " entradas_de_enlace=" + t.enlacesVeh.size(), ok);
	}

	static void p2Nativa() {
		String obs;
		boolean ok = false;
		try {
			Config c = cfg("P2", true, RoutingConfigGroup.AccessEgressType.accessEgressModeToLink);
			Scenario s = escenario(c);
			Person a = persona(s, "p2", "walk", "VE0", 125, 0, "VO3", 875, 0, 8 * 3600);
			Traza t = correr(s, null, null);
			List<Leg> ls = tramos(a);
			Leg red = ls.stream().filter(x -> x.getMode().equals("walk")).findFirst().orElse(null);
			boolean esRed = red != null && red.getRoute() instanceof NetworkRoute;
			ok = esRed && soloP(desc(red)) && t.enlacesVeh.isEmpty() && t.atascados.isEmpty();
			obs = resumen(a) + " eventos=" + t.tramos.get("p2") + " entradas_de_enlace=" + t.enlacesVeh.size();
		} catch (RuntimeException e) {
			obs = "EXCEPCION: " + e.getClass().getSimpleName() + ": " + String.valueOf(e.getMessage());
		}
		anota("P2", "via nativa de MATSim: walk en networkModes y fuera de mainMode, accessEgressModeToLink", "tramo walk con NetworkRoute solo por enlaces de P, sin eventos de enlace; el enlace de salida es el mas cercano (sin regla de lado)", obs, ok);
	}

	static void lineas(Scenario s, ConectoresDef d) {
		TransitSchedule sch = s.getTransitSchedule();
		TransitScheduleFactory f = sch.getFactory();
		VehicleType tb = VehicleUtils.createVehicleType(Id.create("bus_servicio", VehicleType.class));
		tb.getCapacity().setSeats(40);
		tb.getCapacity().setStandingRoom(30);
		tb.setNetworkMode("bus");
		s.getTransitVehicles().addVehicleType(tb);
		// L1 hacia el este por la calle principal: paradas en la acera sur
		String[][] p1 = {{"S1", "250", "VE0"}, {"S2", "950", "VE3"}, {"S3", "2750", "VE10"}};
		List<TransitRouteStop> st1 = new ArrayList<>();
		int k = 0;
		for (String[] p : p1) {
			double x = Double.parseDouble(p[1]);
			TransitStopFacility sf = f.createTransitStopFacility(Id.create(p[0], TransitStopFacility.class), new Coord(x, -10), false);
			sf.setLinkId(Id.createLinkId(p[2]));
			sch.addStopFacility(sf);
			st1.add(f.createTransitRouteStop(sf, k * 120.0, k * 120.0));
			k++;
		}
		// conectores de las paradas de L1 a la acera sur: S1 en el nodo s1; S2 y S3 a mitad de tramo (se une al nodo mas cercano)
		ancla(s, d, "S1", 250, -10, "s1", 2);
		ancla(s, d, "S2", 950, -10, "s4", 2 + 50);
		ancla(s, d, "S3", 2750, -10, "s11", 2);
		List<Id<Link>> medio = new ArrayList<>();
		for (int i = 1; i <= 10; i++) {
			medio.add(Id.createLinkId("VE" + i));
		}
		TransitRoute r1 = f.createTransitRoute(Id.create("R1", TransitRoute.class), RouteUtils.createLinkNetworkRouteImpl(Id.createLinkId("VE0"), medio, Id.createLinkId("VE11")), st1, "bus");
		TransitLine l1 = f.createTransitLine(Id.create("L1", TransitLine.class));
		// L3 hacia el norte por la transversal: paradas en la acera este
		TransitStopFacility t1 = f.createTransitStopFacility(Id.create("T1", TransitStopFacility.class), new Coord(1010, 60), false);
		t1.setLinkId(Id.createLinkId("VN0"));
		TransitStopFacility t2 = f.createTransitStopFacility(Id.create("T2", TransitStopFacility.class), new Coord(1010, 1400), false);
		t2.setLinkId(Id.createLinkId("VN1"));
		sch.addStopFacility(t1);
		sch.addStopFacility(t2);
		ancla(s, d, "T1", 1010, 60, "n4e", 2 + 52);
		ancla(s, d, "T2", 1010, 1400, "te1", 2 + 100);
		TransitRoute r3 = f.createTransitRoute(Id.create("R3", TransitRoute.class), RouteUtils.createLinkNetworkRouteImpl(Id.createLinkId("VN0"), List.of(), Id.createLinkId("VN1")),
				List.of(f.createTransitRouteStop(t1, 0, 0), f.createTransitRouteStop(t2, 120, 120)), "bus");
		TransitLine l3 = f.createTransitLine(Id.create("L3", TransitLine.class));
		for (int i = 0; i < 36; i++) {
			for (Object[] rr : new Object[][]{{r1, "L1"}, {r3, "L3"}}) {
				TransitRoute r = (TransitRoute) rr[0];
				var dep = f.createDeparture(Id.create(rr[1] + "_" + i, org.matsim.pt.transitSchedule.api.Departure.class), 6 * 3600 + i * 300.0);
				Id<Vehicle> vid = Id.create("bus_" + rr[1] + "_" + i, Vehicle.class);
				dep.setVehicleId(vid);
				s.getTransitVehicles().addVehicle(VehicleUtils.createVehicle(vid, tb));
				r.addDeparture(dep);
			}
		}
		l1.addRoute(r1);
		l3.addRoute(r3);
		sch.addTransitLine(l1);
		sch.addTransitLine(l3);
	}

	static void p3p4p5() {
		Config c = cfg("P345", false, RoutingConfigGroup.AccessEgressType.none);
		conTp(c);
		Scenario s = escenario(c);
		ConectoresDef d = tablaV();
		lineas(s, d);
		// P3a: casa en la acera sur (misma acera que la parada S1): acceso de 125 m + conector
		Person a = persona(s, "p3a", "pt", "VE0", 125, 0, "VE11", 2875, 0, 7 * 3600);
		// P3b: casa en la acera norte: para llegar a S1 hay que cruzar por el paso de x = 0 (125 + 16 + 250 m)
		Person b = persona(s, "p3b", "pt", "VO0", 125, 0, "VE11", 2875, 0, 7 * 3600);
		// P4: transbordo de L1 (S2, acera sur) a L3 (T1, acera este de la transversal): 89 m en linea recta
		Person t4 = persona(s, "p4", "pt", "VE0", 125, 0, "VN1", 1000, 1400, 7 * 3600);
		// P5: destino cercano por P: andar cuesta menos que el transporte publico
		Person p5 = persona(s, "p5", "pt", "VE0", 125, 0, "VE1", 400, 0, 7 * 3600);
		ModuloP m = modulo(s, d);
		Traza t = correr(s, m, null);

		List<Leg> la = tramos(a);
		boolean okA = la.size() == 3 && la.get(0).getMode().equals("walk") && soloP(desc(la.get(0))) && !desc(la.get(0)).contains("PX") && Math.abs(la.get(0).getRoute().getDistance() - (125 + 8 + 2)) < 2
				&& la.get(1).getRoute() instanceof TransitPassengerRoute && soloP(desc(la.get(2))) && t.atascados.isEmpty();
		anota("P3a", "transporte publico: acceso y salida por P, parada en la misma acera", "walk 135 m por PS0 hasta el ancla de S1, bus, walk por la acera sur", resumen(a), okA);
		List<Leg> lb = tramos(b);
		boolean okB = lb.size() == 3 && soloP(desc(lb.get(0))) && desc(lb.get(0)).contains("PX0") && Math.abs(lb.get(0).getRoute().getDistance() - (125 + 16 + 250 + 8 + 2)) < 2;
		anota("P3b", "parada en la acera correcta: desde la acera de enfrente se cruza por el paso, no en linea recta (125 m)", "acceso de 401 m por PN0, PX0 y PS0", resumen(b), okB);

		List<Leg> l4 = tramos(t4);
		Leg tr = null;
		for (int i = 1; i < l4.size() - 1; i++) {
			if (l4.get(i).getMode().equals("walk") && l4.get(i - 1).getRoute() instanceof TransitPassengerRoute && l4.get(i + 1).getRoute() instanceof TransitPassengerRoute) {
				tr = l4.get(i);
			}
		}
		double mtt = s.getTransitSchedule().getMinimalTransferTimes().get(Id.create("S2", TransitStopFacility.class), Id.create("T1", TransitStopFacility.class));
		// S2 (950,-10) -> acera sur -> paso x = 1250 -> acera norte -> T1 (1010,60): 2 + 300 + 16 + 242 + 52 + 2 = 614 m
		boolean ok4 = tr != null && soloP(desc(tr)) && desc(tr).contains("PX5") && Math.abs(tr.getRoute().getDistance() - 614) < 3 && Math.abs(mtt - Math.ceil(614 / V)) < 3 && t.atascados.isEmpty();
		anota("P4", "transbordo por P entre S2 y T1 (89 m en linea recta)", "tramo walk de 614 m por el paso de x = 1250; minimalTransferTime de 459 s", resumen(t4) + " mtt=" + mtt + " " + m.resumenTransbordos, ok4);

		List<Leg> l5 = tramos(p5);
		boolean ok5 = l5.size() == 1 && l5.get(0).getMode().equals("walk") && soloP(desc(l5.get(0))) && Math.abs(l5.get(0).getRoute().getDistance() - (275 + 16)) < 2 && RaptorPorP.A_PIE_POR_COSTE.get() >= 1;
		anota("P5", "viaje entero a pie decidido con el tiempo por P", "1 tramo walk de 291 m por la acera sur", resumen(p5) + " a_pie_por_coste=" + RaptorPorP.A_PIE_POR_COSTE.get(), ok5);
	}

	static void p6Coche() {
		Config c = cfg("P6", false, RoutingConfigGroup.AccessEgressType.accessEgressModeToLink);
		Scenario s = escenario(c);
		// casa en la calle peatonal (enlace de P): el coche esta en la calle principal y hay que andar hasta el
		Person a = persona(s, "p6", "car", "PH_f", 500, 300, "VE10", 2625, 0, 8 * 3600);
		Traza t = correr(s, modulo(s, tablaV()), null);
		List<Leg> ls = tramos(a);
		Leg w0 = ls.get(0);
		boolean hayCoche = ls.stream().anyMatch(x -> x.getMode().equals("car"));
		boolean ok = hayCoche && w0.getMode().equals("walk") && soloP(desc(w0)) && desc(w0).contains("PH") && w0.getRoute().getDistance() > 290 && t.atascados.isEmpty()
				&& ls.stream().filter(x -> x.getMode().equals("walk")).allMatch(x -> soloP(desc(x)));
		anota("P6", "acceso a pie al coche aparcado con accessEgressModeToLink: de la calle peatonal al enlace de V donde esta el coche", "walk por PH (292 m o mas) antes del tramo car; todos los tramos walk por P", resumen(a) + " eventos=" + t.tramos.get("p6"), ok);
	}

	/**
	 * P7: con acceso intermodal, SwissRailRaptor intercala un «transbordo» a pie entre el acceso y la primera subida (llega
	 * a la parada vecina S2 y de ahi va a T1), porque compara el acceso directo a T1 con la espera incluida. Solo lo hace si
	 * alguna parada de acceso tiene una ruta que ya no pasa a esa hora. RaptorPorP lo funde en un acceso directo por P a
	 * T1, que nunca tarda mas. P7b reproduce el comportamiento sin fundir.
	 */
	static void p7Fusion() {
		String[] obs = new String[2];
		int[] antes = new int[2];
		double[] andado = new double[2];
		boolean[] directo = new boolean[2];
		for (int k = 0; k < 2; k++) {
			RaptorPorP.FUNDIR = k == 0;
			try {
				Config c = cfg("P7_" + (k == 0 ? "fundido" : "sin_fundir"), false, RoutingConfigGroup.AccessEgressType.none);
				conTp(c);
				Scenario s = escenario(c);
				ConectoresDef d = tablaV();
				lineas(s, d);
				// Una linea que ya no pasa a esa hora (L9, de S1 a S2, unica salida a las 5:00). El Raptor solo estudia los
				// transbordos desde las paradas de acceso si alguna de ellas tiene una ruta sin mas salidas (hasIntermodalAccess).
				TransitSchedule sch = s.getTransitSchedule();
				TransitScheduleFactory f = sch.getFactory();
				TransitRoute r9 = f.createTransitRoute(Id.create("R9", TransitRoute.class),
						RouteUtils.createLinkNetworkRouteImpl(Id.createLinkId("VE0"), List.of(Id.createLinkId("VE1"), Id.createLinkId("VE2")), Id.createLinkId("VE3")),
						List.of(f.createTransitRouteStop(sch.getFacilities().get(Id.create("S1", TransitStopFacility.class)), 0, 0),
								f.createTransitRouteStop(sch.getFacilities().get(Id.create("S2", TransitStopFacility.class)), 120, 120)), "bus");
				var dep9 = f.createDeparture(Id.create("L9_0", org.matsim.pt.transitSchedule.api.Departure.class), 5 * 3600.0);
				Id<Vehicle> v9 = Id.create("bus_L9_0", Vehicle.class);
				dep9.setVehicleId(v9);
				s.getTransitVehicles().addVehicle(VehicleUtils.createVehicle(v9, s.getTransitVehicles().getVehicleTypes().get(Id.create("bus_servicio", VehicleType.class))));
				r9.addDeparture(dep9);
				TransitLine l9 = f.createTransitLine(Id.create("L9", TransitLine.class));
				l9.addRoute(r9);
				sch.addTransitLine(l9);
				// casa en la acera sur junto a S2 (linea L1); destino junto a T2 (linea L3). Se sube en T1: a 89 m de S2 en linea recta y a 614 m por P
				// Sale a las 6:57:30: directo llega a T1 a las 7:05:50 y espera 250 s al autobus de las 7:10; por S2 llega a las 7:07:09.
				// El Raptor compara 500 s andando + 250 s de espera (directo) con 579 s andando (por S2), y andar cuesta el doble
				// que esperar: 1250 frente a 1158, gana S2 aunque se ande 79 s mas.
				Person a = persona(s, "p7", "pt", "VE3", 900, 0, "VN1", 1000, 1400, 6 * 3600 + 57 * 60 + 30);
				Traza t = correr(s, modulo(s, d), null);
				List<Leg> l = tramos(a);
				for (Leg x : l) {
					if (x.getRoute() instanceof TransitPassengerRoute) {
						break;
					}
					antes[k]++;
					andado[k] += x.getRoute().getDistance();
				}
				boolean hayTp = l.stream().anyMatch(x -> x.getRoute() instanceof TransitPassengerRoute);
				directo[k] = hayTp && antes[k] == 1 && soloP(desc(l.get(0))) && !desc(l.get(0)).contains("Pc_S2") && desc(l.get(0)).contains("Pc_T1") && t.atascados.isEmpty();
				obs[k] = resumen(a) + " tramos_a_pie_antes_de_subir=" + antes[k] + " accesos_fundidos=" + RaptorPorP.ACCESOS_RECALCULADOS.get();
			} catch (RuntimeException e) {
				obs[k] = "EXCEPCION: " + e.getClass().getSimpleName() + ": " + String.valueOf(e.getMessage());
			} finally {
				RaptorPorP.FUNDIR = true;
			}
		}
		// directo a T1: 8 + 100 + 250 + 16 + 242 + 54 = 670 m. Pasando por S2: 160 m hasta S2 y 614 m de S2 a T1 = 774 m
		anota("P7a", "el «transbordo» que el Raptor intercala junto al acceso se funde en un acceso directo por P a la parada de subida", "1 tramo walk de 670 m hasta T1 antes de subir, sin pasar por el ancla de S2",
				obs[0], directo[0] && Math.abs(andado[0] - 670) < 3);
		anota("P7b", "sin fundir: SwissRailRaptor con acceso intermodal da acceso a S2 + tramo de S2 a T1 + subida en T1", "2 tramos walk antes de subir, 774 m en total", obs[1],
				antes[1] == 2 && Math.abs(andado[1] - 774) < 3);
	}

	static void g1Guardia() {
		long[] abortos = new long[2];
		long[] olvidos = new long[2];
		String[] obs = new String[2];
		for (int k = 0; k < 2; k++) {
			Config c = cfg("G1_" + (k == 0 ? "olvida" : "no_olvida"), false, RoutingConfigGroup.AccessEgressType.none);
			Scenario s = ScenarioUtils.createScenario(c);
			VehicleType tc = VehicleUtils.createVehicleType(Id.create("car", VehicleType.class));
			tc.setNetworkMode("car");
			s.getVehicles().addVehicleType(tc);
			VehicleType tb = VehicleUtils.createVehicleType(Id.create("bus", VehicleType.class));
			tb.setNetworkMode("bus");
			s.getVehicles().addVehicleType(tb);
			Network n = s.getNetwork();
			for (int i = 0; i <= 5; i++) {
				nodo(n, "g" + i, 500.0 * i, 0);
			}
			for (int i = 1; i <= 5; i++) {
				enlace(n, "l" + i, "g" + (i - 1), "g" + i, 500, 13.9, "car,bus");
			}
			// secuencia prohibida de varios enlaces: l1 -> l2 -> l3 (coche)
			DisallowedNextLinks dnl = new DisallowedNextLinks();
			dnl.addDisallowedLinkSequence("car", List.of(Id.createLinkId("l2"), Id.createLinkId("l3")));
			NetworkUtils.setDisallowedNextLinks(n.getLinks().get(Id.createLinkId("l1")), dnl);
			Population p = s.getPopulation();
			// g1: llega por l1 y aparca en l2 (enlace intermedio); una hora despues sale por l3 hasta l4. Ningun viaje contiene la secuencia entera.
			Person g1 = p.getFactory().createPerson(Id.createPersonId("g1"));
			Plan pl = p.getFactory().createPlan();
			Activity h = p.getFactory().createActivityFromLinkId("h", Id.createLinkId("l1"));
			h.setCoord(new Coord(250, 0));
			h.setEndTime(8 * 3600);
			pl.addActivity(h);
			Leg a1 = p.getFactory().createLeg("car");
			TripStructureUtils.setRoutingMode(a1, "car");
			a1.setRoute(RouteUtils.createLinkNetworkRouteImpl(Id.createLinkId("l1"), List.of(), Id.createLinkId("l2")));
			pl.addLeg(a1);
			Activity st = p.getFactory().createActivityFromLinkId("s", Id.createLinkId("l2"));
			st.setCoord(new Coord(750, 0));
			st.setEndTime(9 * 3600);
			pl.addActivity(st);
			Leg a2 = p.getFactory().createLeg("car");
			TripStructureUtils.setRoutingMode(a2, "car");
			a2.setRoute(RouteUtils.createLinkNetworkRouteImpl(Id.createLinkId("l2"), List.of(Id.createLinkId("l3")), Id.createLinkId("l4")));
			pl.addLeg(a2);
			Activity w = p.getFactory().createActivityFromLinkId("w", Id.createLinkId("l4"));
			w.setCoord(new Coord(1750, 0));
			pl.addActivity(w);
			g1.addPlan(pl);
			g1.setSelectedPlan(pl);
			p.addPerson(g1);
			// g2 (control): un solo viaje l1 -> l2 -> l3 -> l4 con la secuencia prohibida entera: la guardia debe abortarlo siempre
			Person g2 = p.getFactory().createPerson(Id.createPersonId("g2"));
			Plan pl2 = p.getFactory().createPlan();
			Activity h2 = p.getFactory().createActivityFromLinkId("h", Id.createLinkId("l1"));
			h2.setCoord(new Coord(250, 0));
			h2.setEndTime(10 * 3600);
			pl2.addActivity(h2);
			Leg b1 = p.getFactory().createLeg("car");
			TripStructureUtils.setRoutingMode(b1, "car");
			b1.setRoute(RouteUtils.createLinkNetworkRouteImpl(Id.createLinkId("l1"), List.of(Id.createLinkId("l2"), Id.createLinkId("l3")), Id.createLinkId("l4")));
			pl2.addLeg(b1);
			Activity w2 = p.getFactory().createActivityFromLinkId("w", Id.createLinkId("l4"));
			w2.setCoord(new Coord(1750, 0));
			pl2.addActivity(w2);
			g2.addPlan(pl2);
			g2.setSelectedPlan(pl2);
			p.addPerson(g2);
			GuardiaGirosQSim g = new GuardiaGirosQSim(s, k == 0);
			Traza t = correr(s, null, g);
			abortos[k] = g.abortosGiro.get();
			olvidos[k] = g.olvidos.get();
			obs[k] = "abortos_giro=" + g.abortosGiro + " olvidos=" + g.olvidos + " atascados=" + t.atascados + " registro=" + g.registro;
		}
		anota("G1a", "guardia que olvida al aparcar: el coche que completa l1-l2-l3 entre dos viajes no se aborta; el que la hace en un viaje, si", "1 aborto (g2) y g1 llega", obs[0],
				abortos[0] == 1 && obs[0].contains("atascados=[g2]") && olvidos[0] >= 1);
		anota("G1b", "comportamiento anterior (sin olvidar): reproduce el aborto de T10", "2 abortos (g1 y g2)", obs[1], abortos[1] == 2);
	}
}
