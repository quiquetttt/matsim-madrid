package org.matsim.project.madrid.permisos;

import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.events.Event;
import org.matsim.api.core.v01.events.LinkEnterEvent;
import org.matsim.api.core.v01.events.PersonArrivalEvent;
import org.matsim.api.core.v01.events.PersonStuckEvent;
import org.matsim.api.core.v01.events.VehicleEntersTrafficEvent;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.api.core.v01.population.Population;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.QSimConfigGroup;
import org.matsim.core.config.groups.ReplanningConfigGroup;
import org.matsim.core.config.groups.RoutingConfigGroup;
import org.matsim.core.config.groups.ScoringConfigGroup;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.controler.Controler;
import org.matsim.core.controler.OutputDirectoryHierarchy;
import org.matsim.core.controler.OutputDirectoryLogging;
import org.matsim.core.events.handler.BasicEventHandler;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.network.turnRestrictions.DisallowedNextLinks;
import org.matsim.core.router.TripStructureUtils;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.project.madrid.verificacionv.GuardiaGirosQSim;
import org.matsim.vehicles.VehicleType;
import org.matsim.vehicles.VehicleUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Casos minimos del problema 2+3: una puerta G en mitad del camino corto S-A-G-B-T, con un rodeo A-C-D-B.
 *
 * <pre>
 *   S --SA--> A --AG--> G --GB--> B --BT--> T        camino corto: AG + GB = 1000 m
 *             A --AC--> C --CD--> D --DB--> B        rodeo: 3000 m
 *   y los inversos GA y BG, para poder dar la vuelta ante la puerta.
 * </pre>
 *
 * P1 prohibir_movimiento: DisallowedNextLinks AG-&gt;GB. El paso rodea; se llega al enlace AG (delante de la puerta).
 * P1b limite conocido (S-05): destino en GB, justo detras de la puerta prohibida: el router no comprueba el ultimo
 *     giro y la guardia de QSim lo aborta. Por eso esos destinos se filtran antes de simular.
 * P2 solo_destino en el nodo: penalizacion en los enlaces que salen de G (GB y GA). El paso rodea; el destino entra.
 * P3 solo_destino en la via: AG y GB penalizados. El paso rodea; el destino entra.
 * P4 penalizacion menor que el rodeo: el paso cruza (comprueba que es un coste, no una prohibicion).
 *
 * El resultado esperado esta escrito antes de ejecutar. Uso: CasosMinimosPermisos dirSalidaNuevo
 */
public final class CasosMinimosPermisos {

	private static final String TODOS = "car";
	private static Path salida;
	private static final List<String> RES = new ArrayList<>();
	private static int superados = 0;
	private static int total = 0;

	private CasosMinimosPermisos() {
	}

	public static void main(String[] args) throws IOException {
		salida = Path.of(args[0]);
		if (Files.exists(salida)) {
			throw new IllegalStateException("La salida ya existe: " + salida);
		}
		Files.createDirectories(salida);
		caso("P1", "prohibir_movimiento en la puerta (DisallowedNextLinks)", true, 0, false, Map.of("paso", new String[]{"SA", "BT"}, "delante", new String[]{"SA", "AG"}),
				Map.of("paso", List.of("SA", "AC", "CD", "DB", "BT"), "delante", List.of("SA", "AG")), 0);
		caso("P1b", "limite S-05: destino justo detras de una puerta prohibida", true, 0, false, Map.of("detras", new String[]{"SA", "GB"}),
				Map.of("detras", List.of()), 1);
		caso("P2", "solo_destino en el nodo: penalizacion en los enlaces que salen de la puerta", false, 3600, true, Map.of("paso", new String[]{"SA", "BT"}, "destino", new String[]{"SA", "GB"}),
				Map.of("paso", List.of("SA", "AC", "CD", "DB", "BT"), "destino", List.of("SA", "AG", "GB")), 0);
		caso("P3", "solo_destino en la via: enlaces AG y GB penalizados", false, 3600, false, Map.of("paso", new String[]{"SA", "BT"}, "destino", new String[]{"SA", "GB"}),
				Map.of("paso", List.of("SA", "AC", "CD", "DB", "BT"), "destino", List.of("SA", "AG", "GB")), 0);
		caso("P4", "penalizacion (60 s) menor que el rodeo (200 s): es un coste, no una prohibicion", false, 60, true, Map.of("paso", new String[]{"SA", "BT"}),
				Map.of("paso", List.of("SA", "AG", "GB", "BT")), 0);
		String json = "{\"superados\":" + superados + ",\"total\":" + total + ",\"casos\":[\n" + String.join(",\n", RES) + "\n]}\n";
		Files.writeString(salida.resolve("resultados_minimos_permisos.json"), json, StandardCharsets.UTF_8);
		System.out.println("RESULTADO " + superados + "/" + total);
	}

	private static void caso(String id, String titulo, boolean dnl, double penal, boolean penalEnNodo, Map<String, String[]> agentes, Map<String, List<String>> esperado, int abortosEsperados) {
		Config c = ConfigUtils.createConfig();
		c.controller().setOutputDirectory(salida.resolve(id).toString());
		c.controller().setOverwriteFileSetting(OutputDirectoryHierarchy.OverwriteFileSetting.failIfDirectoryExists);
		c.controller().setLastIteration(0);
		c.controller().setCreateGraphsInterval(0);
		c.controller().setWriteTripsInterval(0);
		c.controller().setLegHistogramInterval(0);
		c.controller().setLegDurationsInterval(0);
		c.global().setRandomSeed(4711);
		c.global().setNumberOfThreads(1);
		c.qsim().setNumberOfThreads(1);
		c.qsim().setMainModes(Set.of("car"));
		c.qsim().setVehiclesSource(QSimConfigGroup.VehiclesSource.modeVehicleTypesFromVehiclesData);
		c.qsim().setEndTime(30 * 3600);
		c.routing().setNetworkModes(Set.of("car"));
		c.routing().setAccessEgressType(RoutingConfigGroup.AccessEgressType.none);
		c.routing().setNetworkRouteConsistencyCheck(RoutingConfigGroup.NetworkRouteConsistencyCheck.disable);
		c.controller().setRoutingAlgorithmType(org.matsim.core.config.groups.ControllerConfigGroup.RoutingAlgorithmType.SpeedyALT);
		for (String a : List.of("h", "w")) {
			c.scoring().addActivityParams(new ScoringConfigGroup.ActivityParams(a).setTypicalDuration(8 * 3600));
		}
		c.replanning().addStrategySettings(new ReplanningConfigGroup.StrategySettings().setStrategyName("KeepLastSelected").setWeight(1.0));
		Scenario s = ScenarioUtils.createScenario(c);
		VehicleType t = VehicleUtils.createVehicleType(Id.create("car", VehicleType.class));
		t.setNetworkMode("car");
		s.getVehicles().addVehicleType(t);
		Network n = s.getNetwork();
		String[][] nodos = {{"S", "0", "0"}, {"A", "1000", "0"}, {"G", "1500", "0"}, {"B", "2000", "0"}, {"T", "3000", "0"}, {"C", "1000", "1000"}, {"D", "2000", "1000"}};
		for (String[] x : nodos) {
			n.addNode(n.getFactory().createNode(Id.createNodeId(x[0]), new Coord(Double.parseDouble(x[1]), Double.parseDouble(x[2]))));
		}
		String[][] enlaces = {{"SA", "S", "A", "1000"}, {"AG", "A", "G", "500"}, {"GB", "G", "B", "500"}, {"BT", "B", "T", "1000"}, {"GA", "G", "A", "500"}, {"BG", "B", "G", "500"},
				{"AC", "A", "C", "1000"}, {"CD", "C", "D", "1000"}, {"DB", "D", "B", "1000"}};
		for (String[] x : enlaces) {
			Link l = n.getFactory().createLink(Id.createLinkId(x[0]), n.getNodes().get(Id.createNodeId(x[1])), n.getNodes().get(Id.createNodeId(x[2])));
			l.setLength(Double.parseDouble(x[3]));
			l.setFreespeed(10);
			l.setCapacity(3600);
			l.setNumberOfLanes(1);
			l.setAllowedModes(Set.of(TODOS));
			n.addLink(l);
		}
		if (dnl) {
			// Atravesar la puerta en los dos sentidos queda prohibido; dar la vuelta (AG->GA, BG->GB) sigue permitido.
			prohibir(n, "AG", "GB");
			prohibir(n, "BG", "GA");
		}
		PenalizacionAcceso pen = PenalizacionAcceso.vacia();
		if (penal > 0) {
			for (String l : penalEnNodo ? List.of("GB", "GA") : List.of("AG", "GB", "GA", "BG")) {
				pen.poner(n, "car", l, penal);
			}
		}
		Population p = s.getPopulation();
		for (Map.Entry<String, String[]> e : new TreeMap<>(agentes).entrySet()) {
			Person a = p.getFactory().createPerson(Id.createPersonId(e.getKey()));
			Plan plan = p.getFactory().createPlan();
			Activity h = p.getFactory().createActivityFromLinkId("h", Id.createLinkId(e.getValue()[0]));
			h.setEndTime(8 * 3600);
			plan.addActivity(h);
			Leg leg = p.getFactory().createLeg("car");
			TripStructureUtils.setRoutingMode(leg, "car");
			plan.addLeg(leg);
			plan.addActivity(p.getFactory().createActivityFromLinkId("w", Id.createLinkId(e.getValue()[1])));
			a.addPlan(plan);
			a.setSelectedPlan(plan);
			p.addPerson(a);
		}
		Controler ctl = new Controler(s);
		Map<String, List<String>> rutas = new TreeMap<>();
		Map<String, String> veh = new HashMap<>();
		List<String> llegan = new ArrayList<>();
		List<String> atascados = new ArrayList<>();
		ctl.addOverridingModule(new AbstractModule() {
			@Override
			public void install() {
				addTravelDisutilityFactoryBinding("car").toInstance(pen.fabrica("car"));
				addEventHandlerBinding().toInstance((BasicEventHandler) (Event ev) -> {
					if (ev instanceof VehicleEntersTrafficEvent x) {
						veh.put(x.getVehicleId().toString(), x.getPersonId().toString());
						rutas.computeIfAbsent(x.getPersonId().toString(), k -> new ArrayList<>()).add(x.getLinkId().toString());
					} else if (ev instanceof LinkEnterEvent x) {
						rutas.get(veh.get(x.getVehicleId().toString())).add(x.getLinkId().toString());
					} else if (ev instanceof PersonArrivalEvent x) {
						llegan.add(x.getPersonId().toString());
					} else if (ev instanceof PersonStuckEvent x) {
						atascados.add(x.getPersonId().toString());
					}
				});
			}
		});
		GuardiaGirosQSim g = new GuardiaGirosQSim(s);
		GuardiaGirosQSim.instalar(ctl, s, g);
		String error = "";
		try {
			ctl.run();
		} catch (RuntimeException ex) {
			error = ex.getClass().getSimpleName() + ": " + ex.getMessage();
		} finally {
			OutputDirectoryLogging.closeOutputDirLogging();
		}
		long abortos = g.abortosGiro.get() + g.abortosModo.get();
		boolean ok = error.isEmpty() && abortos == abortosEsperados;
		for (Map.Entry<String, List<String>> e : esperado.entrySet()) {
			if (e.getValue().isEmpty()) {
				ok &= !llegan.contains(e.getKey());
			} else {
				ok &= e.getValue().equals(rutas.get(e.getKey())) && llegan.contains(e.getKey());
			}
		}
		total++;
		if (ok) {
			superados++;
		}
		RES.add("{\"id\":\"" + id + "\",\"caso\":\"" + titulo + "\",\"esperado\":\"" + new TreeMap<>(esperado) + "; abortos de la guardia " + abortosEsperados + "\",\"observado\":\"rutas " + rutas + "; llegan " + llegan
				+ "; abortos de la guardia " + abortos + (error.isEmpty() ? "" : "; error " + error.replace("\"", "'")) + "\",\"superado\":" + ok + "}");
		System.out.println((ok ? "OK    " : "FALLA ") + id + " " + titulo + " | rutas " + rutas + " llegan " + llegan + " abortos " + abortos + " " + error);
	}

	private static void prohibir(Network n, String desde, String hacia) {
		Link l = n.getLinks().get(Id.createLinkId(desde));
		DisallowedNextLinks d = NetworkUtils.getDisallowedNextLinks(l);
		if (d == null) {
			d = new DisallowedNextLinks();
			NetworkUtils.setDisallowedNextLinks(l, d);
		}
		d.addDisallowedLinkSequence("car", List.of(Id.createLinkId(hacia)));
	}
}
