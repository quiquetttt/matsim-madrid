package org.matsim.project.madrid.peatonal;

import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.core.config.Config;
import org.matsim.core.config.groups.RoutingConfigGroup;
import org.matsim.core.population.routes.RouteUtils;
import org.matsim.pt.routes.TransitPassengerRoute;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitScheduleFactory;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;
import org.matsim.vehicles.Vehicle;
import org.matsim.vehicles.VehicleType;
import org.matsim.vehicles.VehicleUtils;

import java.util.List;

import static org.matsim.project.madrid.peatonal.CasosMinimosP.V;
import static org.matsim.project.madrid.peatonal.CasosMinimosP.ancla;
import static org.matsim.project.madrid.peatonal.CasosMinimosP.anota;
import static org.matsim.project.madrid.peatonal.CasosMinimosP.cfg;
import static org.matsim.project.madrid.peatonal.CasosMinimosP.conTp;
import static org.matsim.project.madrid.peatonal.CasosMinimosP.correr;
import static org.matsim.project.madrid.peatonal.CasosMinimosP.desc;
import static org.matsim.project.madrid.peatonal.CasosMinimosP.escenario;
import static org.matsim.project.madrid.peatonal.CasosMinimosP.lineas;
import static org.matsim.project.madrid.peatonal.CasosMinimosP.nodo;
import static org.matsim.project.madrid.peatonal.CasosMinimosP.persona;
import static org.matsim.project.madrid.peatonal.CasosMinimosP.resumen;
import static org.matsim.project.madrid.peatonal.CasosMinimosP.soloP;
import static org.matsim.project.madrid.peatonal.CasosMinimosP.tablaV;
import static org.matsim.project.madrid.peatonal.CasosMinimosP.tramoP;
import static org.matsim.project.madrid.peatonal.CasosMinimosP.tramos;

/**
 * Casos minimos de P v2 en MATSim 2026.0, sobre la misma red de juguete de {@link CasosMinimosP}.
 *
 *  S1-S4 «solo destino»: un recinto con dos puertas no sirve de atajo (S1); se entra como destino (S2), se sale como
 *        origen (S3) y se va de un recinto a otro (S4).
 *  N1    sin tramo recto: una actividad en un trozo sin union con la red no tiene camino; la persona se retira.
 *  T1-T4 tope del viaje entero a pie: viaje a pie por encima del tope (T1); en transporte publico por encima del tope
 *        con ruta (T2) y sin ruta (T3); sin ruta y dentro del tope se anda por P (T4).
 *  T5-T7 el tope se mide por el camino de P: un viaje a pie corto en linea recta y largo por P se retira (T5); una
 *        parada cuyo camino por P supera el tope no sirve de acceso (T6); sin servicio, lo mismo que T5 (T7).
 *  F1    factor de andar infinito: con ruta de transporte publico no se anda el viaje entero aunque andar cueste menos.
 *  F2-F3 parada comun al origen y al destino: el Raptor no da autobus porque a la parada de bajada se llega antes andando
 *        que en el autobus;
 *        con la segunda consulta la ruta de autobus existe: con factor infinito se coge (F2) y con factor 1 se anda el
 *        viaje entero por coste, no por falta de transporte publico (F3).
 *  F4-F5 regla «no se coge el autobus si con el se anda lo mismo o mas que yendo a pie»: el viaje de F2 se anda entero
 *        (F4) y un viaje largo sigue en autobus (F5).
 *  R1    lista de personas a retirar antes de empezar (--retirar-personas de EjecutarP).
 *  P8a-b espera media de un cruce dentro del tiempo del enlace: se suma al tiempo (P8a) y cambia el camino (P8b).
 *  P10a-c transbordos por P con radio 0 en linea recta: un par cercano en linea recta y lejano por P no es transbordo
 *        (P10a); un par a mas de 100 m en linea recta y cerca por P si lo es (P10b); dos paradas en el mismo punto
 *        siguen teniendo transbordo (P10c).
 *  P11a-b paradas de acceso por el tiempo por P: una parada cercana en linea recta y lejana por P no es candidata
 *        (P11a); sin paradas dentro del umbral se amplia a la mas rapida (P11b).
 *  P12   la configuracion con radio en linea recta y transbordos por P se rechaza con un mensaje claro.
 */
final class CasosMinimosPv2 {

	private static final double ESPERA = 21.125;      // semaforo con C = 100 s y g = 35 s: (C - g)^2 / (2 C)

	private CasosMinimosPv2() {
	}

	static void todos() {
		aPie();
		transportePublico();
		p10b();
		p10c();
		p11b();
		topePorP();
		factorInfinito();
		segundaConsulta(Double.POSITIVE_INFINITY);
		segundaConsulta(1.0);
		seAndaMas();
		listaDePersonas();
		p12();
	}

	private static void restringe(Network n, String id) {
		for (String s : new String[]{"_f", "_b"}) {
			n.getLinks().get(Id.createLinkId(id + s)).getAttributes().putAttribute(GrafoP.ATR_ESTADO, GrafoP.RESTRINGIDA);
		}
	}

	private static ModuloP modulo(Scenario s, CasosMinimosP.ConectoresDef d, ModuloP.Opciones op) {
		GrafoP g = new GrafoP(s.getNetwork());
		ConectoresP c = new ConectoresP(g);
		d.vAP.forEach((v, p) -> c.ponerEnlaceV(Id.createLinkId(v), Id.createLinkId(p)));
		d.paradas.forEach((par, p) -> c.ponerParada(par, Id.createLinkId(p)));
		ModuloP m = new ModuloP(g, c, V, op);
		if (s.getConfig().transit().isUseTransit()) {
			m.resumenTransbordos = op.transbordoPorP() ? m.cargarTransbordosPorP(s.getTransitSchedule(), op.umbralTransbordoS())
					: m.cargarTransbordos(s.getTransitSchedule(), s.getConfig().transitRouter().getMaxBeelineWalkConnectionDistance());
		}
		return m;
	}

	private static boolean retirada(Scenario s, ModuloP m, CasosMinimosP.Traza t, String id, String causa) {
		boolean enRegistro = m.sinCamino.registro.stream().anyMatch(l -> l.split("\t")[1].equals(id) && l.split("\t")[3].equals(causa));
		return enRegistro && !s.getPopulation().getPersons().containsKey(Id.createPersonId(id)) && !t.tramos.containsKey(id) && !t.ultimaSalida.containsKey(id);
	}

	private static String registroDe(ModuloP m, String id) {
		return m.sinCamino.registro.stream().filter(l -> l.split("\t")[1].equals(id)).findFirst().orElse("(sin registro)").replace('\t', ' ');
	}

	// ------------------------------------------------------------------ a pie: solo destino, sin tramo recto, tope y esperas

	private static void aPie() {
		Config c = cfg("PV2_a_pie", false, RoutingConfigGroup.AccessEgressType.none);
		Scenario s = escenario(c);
		Network n = s.getNetwork();
		// recinto con dos puertas entre las dos aceras en x = 2000 (PRg1 al sur, PRg2 al norte) y una calle interior PRq
		nodo(n, "q", 2000, -4);
		nodo(n, "qi", 2040, -4);
		tramoP(n, "PRg1", "s8", "q", 4);
		tramoP(n, "PRg2", "q", "n8", 12);
		tramoP(n, "PRq", "q", "qi", 40);
		// segundo recinto, sin salida, en la acera norte en x = 2250
		nodo(n, "z", 2250, 60);
		tramoP(n, "PRz", "n9", "z", 52);
		for (String id : List.of("PRg1", "PRg2", "PRq", "PRz")) {
			restringe(n, id);
		}
		// trozo sin union con la red
		nodo(n, "i1", 2600, 200);
		nodo(n, "i2", 2700, 200);
		tramoP(n, "PI", "i1", "i2", 100);
		for (String sfx : new String[]{"_f", "_b"}) {
			n.getLinks().get(Id.createLinkId("PI" + sfx)).getAttributes().putAttribute(GrafoP.ATR_ESTADO, GrafoP.TROZO);
		}
		// paso de x = 0 con semaforo: la espera media va dentro del tiempo del enlace
		for (String sfx : new String[]{"_f", "_b"}) {
			Link l = n.getLinks().get(Id.createLinkId("PX0" + sfx));
			l.setFreespeed(16.0 / (16.0 / V + ESPERA));
			l.getAttributes().putAttribute(GrafoP.ATR_DEMORA, ESPERA);
		}
		Person s1 = persona(s, "s1", "walk", "VE7", 1900, 0, "VO7", 1900, 0, 8 * 3600);
		Person s2 = persona(s, "s2", "walk", "VE7", 1900, 0, "PRq_f", 2020, -4, 8 * 3600);
		Person s3 = persona(s, "s3", "walk", "PRq_f", 2020, -4, "VO7", 1900, 0, 8 * 3600);
		Person s4 = persona(s, "s4", "walk", "PRq_f", 2020, -4, "PRz_f", 2250, 34, 8 * 3600);
		persona(s, "n1", "walk", "PI_f", 2650, 200, "VE9", 2400, 0, 8 * 3600);
		persona(s, "t1", "walk", "VE0", 125, 0, "VE6", 1625, 0, 8 * 3600);
		Person p8a = persona(s, "p8a", "walk", "VE0", 125, 0, "VO3", 875, 0, 8 * 3600);
		Person p8b = persona(s, "p8b", "walk", "VE2", 620, 0, "VO2", 620, 0, 8 * 3600);
		persona(s, "t5", "walk", "VE8", 2100, 0, "VO8", 2100, 0, 8 * 3600);
		ModuloP m = modulo(s, tablaV(), new ModuloP.Opciones(1.0, 1400.0, false, 0, false, 0, 0));
		CasosMinimosP.Traza t = correr(s, m, null);

		Leg l1 = tramos(s1).get(0);
		anota("S1", "solo destino: un recinto con dos puertas (16 m de acera a acera) no sirve de atajo", "1332 m por el paso de x = 1250, sin enlaces PR",
				resumen(s1), soloP(desc(l1)) && !desc(l1).contains("PR") && desc(l1).contains("PX5") && Math.abs(l1.getRoute().getDistance() - 1332) < 2 && t.atascados.isEmpty());
		Leg l2 = tramos(s2).get(0);
		anota("S2", "solo destino: se entra en el recinto cuando es el destino", "132 m: acera sur, puerta sur y calle interior", resumen(s2),
				soloP(desc(l2)) && desc(l2).contains("PRg1") && Math.abs(l2.getRoute().getDistance() - 132) < 2);
		Leg l3 = tramos(s3).get(0);
		anota("S3", "solo destino: se sale del recinto cuando es el origen, por cualquiera de sus puertas", "140 m: calle interior, puerta norte y acera norte", resumen(s3),
				soloP(desc(l3)) && desc(l3).contains("PRg2") && Math.abs(l3.getRoute().getDistance() - 140) < 2);
		Leg l4 = tramos(s4).get(0);
		anota("S4", "solo destino: de un recinto a otro por la red abierta", "308 m: sale por la puerta norte, acera norte y entra en el segundo recinto", resumen(s4),
				soloP(desc(l4)) && desc(l4).contains("PRg2") && desc(l4).contains("PRz") && Math.abs(l4.getRoute().getDistance() - 308) < 2);
		anota("N1", "sin tramo recto: actividad en un trozo sin union con la red; no hay camino por P", "la persona se retira antes de simular y queda anotada; ningun tramo en linea recta",
				registroDe(m, "n1") + " retiradas=" + m.sinCamino.personasRetiradas, retirada(s, m, t, "n1", SinCaminoP.SIN_CAMINO));
		anota("T1", "tope del viaje entero a pie (1400 m en la prueba): viaje a pie de 1500 m en linea recta", "la persona se retira antes de simular y queda anotada",
				registroDe(m, "t1"), retirada(s, m, t, "t1", SinCaminoP.SUPERA_TOPE));
		anota("T5", "el tope se mide por P: de una acera a la de enfrente en x = 2100 (0 m en linea recta), sin paso cerca: 1732 m por el paso de x = 1250",
				"la persona se retira antes de simular y queda anotada, aunque en linea recta cabe", registroDe(m, "t5"), retirada(s, m, t, "t5", SinCaminoP.SUPERA_TOPE));
		Leg l8 = tramos(p8a).get(0);
		Object esp = l8.getAttributes().getAttribute("esperas_cruces_s");
		anota("P8a", "espera media de un cruce con semaforo (C = 100 s, g = 35 s) dentro del tiempo del enlace", "1032 m por el paso de x = 0 en 771 + 21 = 792 s; esperas_cruces_s = 21,1",
				resumen(p8a) + " esperas_cruces_s=" + esp + " eventos=" + t.tramos.get("p8a"),
				desc(l8).contains("PX0") && Math.abs(l8.getRoute().getDistance() - 1032) < 2 && Math.abs(l8.getTravelTime().seconds() - 792) < 1.5 && esp instanceof Double d && Math.abs(d - 21.1) < 0.05
						&& t.tramos.get("p8a").equals(List.of("walk:" + (int) l8.getTravelTime().seconds())));
		Leg l9 = tramos(p8b).get(0);
		anota("P8b", "dos caminos: 1272 m por el paso con semaforo o 1292 m por el paso sin espera", "se elige el de 1292 m (964 s frente a 970 s)", resumen(p8b),
				desc(l9).contains("PX5") && !desc(l9).contains("PX0") && Math.abs(l9.getRoute().getDistance() - 1292) < 2);
	}

	// ------------------------------------------------------------------ transporte publico: radio 0, acceso por P y tope

	private static Config cfgTp(String caso) {
		Config c = cfg(caso, false, RoutingConfigGroup.AccessEgressType.none);
		conTp(c);
		c.transitRouter().setMaxBeelineWalkConnectionDistance(0.0);
		return c;
	}

	private static boolean hayTp(Person p) {
		return tramos(p).stream().anyMatch(x -> x.getRoute() instanceof TransitPassengerRoute);
	}

	private static long tramosTp(Person p) {
		return tramos(p).stream().filter(x -> x.getRoute() instanceof TransitPassengerRoute).count();
	}

	private static void transportePublico() {
		Config c = cfgTp("PV2_tp");
		Scenario s = escenario(c);
		CasosMinimosP.ConectoresDef d = tablaV();
		lineas(s, d);
		Person q10a = persona(s, "q10a", "pt", "VE0", 125, 0, "VN1", 1000, 1400, 7 * 3600);
		Person q11a = persona(s, "q11a", "pt", "VE0", 250, 0, "VN1", 1000, 1400, 7 * 3600);
		Person t2 = persona(s, "t2", "pt", "VE0", 125, 0, "VE11", 2875, 0, 7 * 3600);
		persona(s, "t3", "pt", "VE0", 125, 0, "VE11", 2875, 0, 23 * 3600);
		Person t4 = persona(s, "t4", "pt", "VE0", 125, 0, "VE1", 400, 0, 23 * 3600);
		long sobreTope0 = RaptorPorP.CON_TP_Y_ANDAR_POR_ENCIMA_DEL_TOPE.get();
		ModuloP m = modulo(s, d, new ModuloP.Opciones(1.0, 2700.0, true, 187.0, true, 970.0, 149.0));
		CasosMinimosP.Traza t = correr(s, m, null);
		TransitSchedule sch = s.getTransitSchedule();
		double mtt = sch.getMinimalTransferTimes().get(Id.create("S2", TransitStopFacility.class), Id.create("T1", TransitStopFacility.class));
		List<Leg> la = tramos(q10a);
		anota("P10a", "radio 0: S2 y T1 estan a 89 m en linea recta y a 614 m por P (459 s > 187 s)", "no es transbordo: sin tiempo cargado y sin ruta que baje en S2 para cambiar; anda 1211 m hasta T1 (904 s, dentro de los 970 s de acceso) y coge un solo autobus",
				resumen(q10a) + " mtt(S2,T1)=" + mtt + " " + m.resumenTransbordos, Double.isNaN(mtt) && tramosTp(q10a) == 1 && la.get(0).getMode().equals("walk") && desc(la.get(0)).contains("Pc_T1") && !desc(la.get(0)).contains("Pc_S")
						&& Math.abs(la.get(0).getTravelTime().seconds() - 904) < 1.5 && t.atascados.isEmpty());
		List<Leg> lb = tramos(q11a);
		anota("P11a", "acceso por P: T1 esta a 762 m en linea recta y a 1320 m por P (985 s > 970 s)", "T1 no es candidata: no hay ruta que suba en T1; el viaje va entero a pie por P", resumen(q11a),
				lb.size() == 1 && lb.get(0).getMode().equals("walk") && soloP(desc(lb.get(0))));
		anota("T2", "tope (2700 m en la prueba): viaje de 2750 m en transporte publico, con ruta", "va en autobus; andar no entra en la comparacion", resumen(t2) + " por_encima_del_tope="
				+ (RaptorPorP.CON_TP_Y_ANDAR_POR_ENCIMA_DEL_TOPE.get() - sobreTope0), hayTp(t2) && RaptorPorP.CON_TP_Y_ANDAR_POR_ENCIMA_DEL_TOPE.get() > sobreTope0);
		anota("T3", "tope: el mismo viaje a las 23:00, sin servicio", "no hay autobus y a pie supera el tope: la persona se retira y queda anotada", registroDe(m, "t3"),
				retirada(s, m, t, "t3", SinCaminoP.SIN_TP_Y_SUPERA_TOPE));
		List<Leg> l4 = tramos(t4);
		anota("T4", "sin servicio y dentro del tope: viaje de 275 m a las 23:00", "1 tramo walk de 291 m por P", resumen(t4),
				l4.size() == 1 && l4.get(0).getMode().equals("walk") && soloP(desc(l4.get(0))) && Math.abs(l4.get(0).getRoute().getDistance() - 291) < 2);
	}

	/** linea nueva de dos paradas con salidas cada 5 minutos desde las 6:00 */
	private static void linea(Scenario s, String nombre, TransitStopFacility a, TransitStopFacility b, String enlaceIni, List<String> medio, String enlaceFin) {
		TransitSchedule sch = s.getTransitSchedule();
		TransitScheduleFactory f = sch.getFactory();
		TransitRoute r = f.createTransitRoute(Id.create("R" + nombre, TransitRoute.class),
				RouteUtils.createLinkNetworkRouteImpl(Id.createLinkId(enlaceIni), medio.stream().map(Id::createLinkId).toList(), Id.createLinkId(enlaceFin)),
				List.of(f.createTransitRouteStop(a, 0, 0), f.createTransitRouteStop(b, 150, 150)), "bus");
		VehicleType tb = s.getTransitVehicles().getVehicleTypes().get(Id.create("bus_servicio", VehicleType.class));
		for (int i = 0; i < 36; i++) {
			var dep = f.createDeparture(Id.create(nombre + "_" + i, org.matsim.pt.transitSchedule.api.Departure.class), 6 * 3600 + i * 300.0);
			Id<Vehicle> vid = Id.create("bus_" + nombre + "_" + i, Vehicle.class);
			dep.setVehicleId(vid);
			s.getTransitVehicles().addVehicle(VehicleUtils.createVehicle(vid, tb));
			r.addDeparture(dep);
		}
		TransitLine l = f.createTransitLine(Id.create(nombre, TransitLine.class));
		l.addRoute(r);
		sch.addTransitLine(l);
	}

	private static TransitStopFacility parada(Scenario s, String id, double x, double y, String enlaceV) {
		TransitStopFacility sf = s.getTransitSchedule().getFactory().createTransitStopFacility(Id.create(id, TransitStopFacility.class), new Coord(x, y), false);
		sf.setLinkId(Id.createLinkId(enlaceV));
		s.getTransitSchedule().addStopFacility(sf);
		return sf;
	}

	private static void p10b() {
		Config c = cfgTp("PV2_p10b");
		Scenario s = escenario(c);
		CasosMinimosP.ConectoresDef d = tablaV();
		lineas(s, d);
		TransitStopFacility x1 = parada(s, "X1", 1100, -10, "VE4");
		TransitStopFacility x2 = parada(s, "X2", 2000, -10, "VE7");
		ancla(s, d, "X1", 1100, -10, "s4", 2 + 100);
		ancla(s, d, "X2", 2000, -10, "s8", 2);
		linea(s, "L6", x1, x2, "VE4", List.of("VE5", "VE6"), "VE7");
		Person q = persona(s, "q10b", "pt", "VE0", 125, 0, "VE7", 2000, 0, 7 * 3600);
		ModuloP m = modulo(s, d, new ModuloP.Opciones(1.0, 3948.0, true, 187.0, true, 400.0, 149.0));
		CasosMinimosP.Traza t = correr(s, m, null);
		double mtt = s.getTransitSchedule().getMinimalTransferTimes().get(Id.create("S2", TransitStopFacility.class), Id.create("X1", TransitStopFacility.class));
		List<Leg> l = tramos(q);
		Leg tr = null;
		for (int i = 1; i < l.size() - 1; i++) {
			if (l.get(i).getMode().equals("walk") && l.get(i - 1).getRoute() instanceof TransitPassengerRoute && l.get(i + 1).getRoute() instanceof TransitPassengerRoute) {
				tr = l.get(i);
			}
		}
		anota("P10b", "radio 0: S2 y X1 estan a 150 m en linea recta (fuera de los 100 m de antes) y a 154 m por P (115 s)", "hay transbordo con el tiempo por P: 2 tramos de autobus y un tramo walk de 154 m entre S2 y X1",
				resumen(q) + " mtt(S2,X1)=" + mtt + " " + m.resumenTransbordos,
				tramosTp(q) == 2 && tr != null && soloP(desc(tr)) && desc(tr).contains("Pc_S2") && desc(tr).contains("Pc_X1") && Math.abs(tr.getRoute().getDistance() - 154) < 2 && Math.abs(mtt - 115) < 1.5
						&& t.atascados.isEmpty());
	}

	private static void p10c() {
		Config c = cfgTp("PV2_p10c");
		Scenario s = escenario(c);
		CasosMinimosP.ConectoresDef d = tablaV();
		lineas(s, d);
		// S2b: otra parada en el mismo punto que S2 (misma ancla de P), de otra linea
		TransitStopFacility s2b = parada(s, "S2b", 950, -10, "VE3");
		d.paradas.put("S2b", "Pc_S2_0_f");
		TransitStopFacility x3 = parada(s, "X3", 2000, -10, "VE7");
		ancla(s, d, "X3", 2000, -10, "s8", 2);
		linea(s, "L7", s2b, x3, "VE3", List.of("VE4", "VE5", "VE6"), "VE7");
		Person q = persona(s, "q10c", "pt", "VE0", 125, 0, "VE7", 2000, 0, 7 * 3600);
		ModuloP m = modulo(s, d, new ModuloP.Opciones(1.0, 3948.0, true, 187.0, true, 400.0, 149.0));
		CasosMinimosP.Traza t = correr(s, m, null);
		double mtt = s.getTransitSchedule().getMinimalTransferTimes().get(Id.create("S2", TransitStopFacility.class), Id.create("S2b", TransitStopFacility.class));
		anota("P10c", "radio 0: S2 y S2b son dos paradas en el mismo punto, de lineas distintas", "sigue habiendo transbordo: 2 tramos de autobus, con cambio en ese punto",
				resumen(q) + " mtt(S2,S2b)=" + mtt + " " + m.resumenTransbordos, tramosTp(q) == 2 && mtt == 0.0 && t.atascados.isEmpty());
	}

	private static void p11b() {
		Config c = cfgTp("PV2_p11b");
		Scenario s = escenario(c);
		CasosMinimosP.ConectoresDef d = tablaV();
		lineas(s, d);
		Person q = persona(s, "q11b", "pt", "PH_f", 500, 300, "VN1", 1000, 1400, 7 * 3600);
		long amp0 = BuscadorParadasP.AMPLIADAS.get();
		ModuloP m = modulo(s, d, new ModuloP.Opciones(1.0, 3948.0, true, 187.0, true, 300.0, 149.0));
		CasosMinimosP.Traza t = correr(s, m, null);
		List<Leg> l = tramos(q);
		anota("P11b", "acceso por P con umbral de 300 s en la prueba: desde el final de la calle peatonal no hay paradas a 300 s (T1 a 637 s, S1 a 791 s)",
				"se amplia a la mas rapida mas 149 s: solo T1; sube en T1", resumen(q) + " ampliadas=" + (BuscadorParadasP.AMPLIADAS.get() - amp0),
				hayTp(q) && l.get(0).getMode().equals("walk") && desc(l.get(0)).contains("Pc_T1") && !desc(l.get(0)).contains("Pc_S1") && BuscadorParadasP.AMPLIADAS.get() > amp0 && t.atascados.isEmpty());
	}

	private static void topePorP() {
		Config c = cfgTp("PV2_tope_por_P");
		Scenario s = escenario(c);
		CasosMinimosP.ConectoresDef d = tablaV();
		lineas(s, d);
		persona(s, "t6", "pt", "PH_f", 500, 300, "VN1", 1000, 1400, 7 * 3600);
		persona(s, "t7", "pt", "VE2", 620, 0, "VO2", 620, 0, 23 * 3600);
		long desc0 = BuscadorParadasP.DESCARTADAS_POR_EL_TOPE.get();
		long sinParadas0 = RaptorPorP.SIN_TP_POR_FALTA_DE_PARADAS.get();
		long soloP0 = RaptorPorP.SIN_TP_Y_SUPERA_TOPE_SOLO_POR_P.get();
		ModuloP m = modulo(s, d, new ModuloP.Opciones(1.0, 800.0, true, 187.0, true, 300.0, 149.0));
		CasosMinimosP.Traza t = correr(s, m, null);
		anota("T6", "tope de acceso por P (800 m en la prueba): desde el final de la calle peatonal la parada mas rapida, T1, esta a 564 m en linea recta y a 853 m por P",
				"T1 no sirve de acceso; sin paradas no hay transporte publico y a pie supera el tope: la persona se retira y queda anotada",
				registroDe(m, "t6") + " caminos_descartados=" + (BuscadorParadasP.DESCARTADAS_POR_EL_TOPE.get() - desc0) + " sin_paradas=" + (RaptorPorP.SIN_TP_POR_FALTA_DE_PARADAS.get() - sinParadas0),
				retirada(s, m, t, "t6", SinCaminoP.SIN_TP_Y_SUPERA_TOPE) && BuscadorParadasP.DESCARTADAS_POR_EL_TOPE.get() > desc0 && RaptorPorP.SIN_TP_POR_FALTA_DE_PARADAS.get() > sinParadas0);
		anota("T7", "tope por P sin servicio: a las 23:00, de una acera a la de enfrente en x = 620 (0 m en linea recta; 1272 m o mas por P)",
				"no hay autobus y a pie supera el tope por P: la persona se retira y queda anotada", registroDe(m, "t7") + " solo_por_P=" + (RaptorPorP.SIN_TP_Y_SUPERA_TOPE_SOLO_POR_P.get() - soloP0),
				retirada(s, m, t, "t7", SinCaminoP.SIN_TP_Y_SUPERA_TOPE) && RaptorPorP.SIN_TP_Y_SUPERA_TOPE_SOLO_POR_P.get() > soloP0);
	}

	private static void factorInfinito() {
		Config c = cfgTp("PV2_factor_inf");
		Scenario s = escenario(c);
		CasosMinimosP.ConectoresDef d = tablaV();
		lineas(s, d);
		Person q = persona(s, "f1", "pt", "VE0", 125, 0, "VE1", 400, 0, 7 * 3600);
		long porCoste0 = RaptorPorP.A_PIE_POR_COSTE.get();
		double antes = RaptorPorP.FACTOR_ANDAR;
		RaptorPorP.FACTOR_ANDAR = Double.POSITIVE_INFINITY;
		try {
			ModuloP m = modulo(s, d, ModuloP.Opciones.porDefecto());
			CasosMinimosP.Traza t = correr(s, m, null);
			anota("F1", "factor de andar infinito: el viaje de P5 (275 m; andar cuesta menos que el autobus)", "va en autobus: con ruta de transporte publico no se anda el viaje entero",
					resumen(q) + " a_pie_por_coste=" + (RaptorPorP.A_PIE_POR_COSTE.get() - porCoste0), hayTp(q) && RaptorPorP.A_PIE_POR_COSTE.get() == porCoste0 && t.atascados.isEmpty());
		} finally {
			RaptorPorP.FACTOR_ANDAR = antes;
		}
	}

	/**
	 * Viaje de 255 m entre S1 y S2, con salida a las 7:00:30. A S1 se llega a las 7:05:14, justo despues de que pase el
	 * autobus de las 7:05; el siguiente deja en S2 a las 7:12. Andando se esta en S2 a las 7:04:36. Como a la unica
	 * parada de bajada con servicio se llega antes andando, el Raptor no guarda la llegada en autobus y no da ruta.
	 */
	private static void segundaConsulta(double factor) {
		boolean inf = Double.isInfinite(factor);
		Config c = cfgTp(inf ? "PV2_segunda_inf" : "PV2_segunda_1");
		Scenario s = escenario(c);
		CasosMinimosP.ConectoresDef d = tablaV();
		lineas(s, d);
		Person q = persona(s, inf ? "f2" : "f3", "pt", "VE2", 620, 0, "VE3", 875, 0, 7 * 3600 + 30);
		long porCoste0 = RaptorPorP.A_PIE_POR_COSTE.get();
		long sinTp0 = RaptorPorP.A_PIE_SIN_TP.get();
		long seg0 = RaptorPorP.SEGUNDAS_CONSULTAS.get();
		long segTp0 = RaptorPorP.SEGUNDAS_CONSULTAS_CON_TP.get();
		double antes = RaptorPorP.FACTOR_ANDAR;
		RaptorPorP.FACTOR_ANDAR = factor;
		try {
			ModuloP m = modulo(s, d, ModuloP.Opciones.porDefecto());
			CasosMinimosP.Traza t = correr(s, m, null);
			long porCoste = RaptorPorP.A_PIE_POR_COSTE.get() - porCoste0;
			long sinTp = RaptorPorP.A_PIE_SIN_TP.get() - sinTp0;
			long seg = RaptorPorP.SEGUNDAS_CONSULTAS.get() - seg0;
			long segTp = RaptorPorP.SEGUNDAS_CONSULTAS_CON_TP.get() - segTp0;
			String obs = resumen(q) + " segundas_consultas=" + seg + " con_autobus=" + segTp + " a_pie_por_coste=" + porCoste + " a_pie_sin_tp=" + sinTp;
			List<Leg> l = tramos(q);
			if (inf) {
				anota("F2", "parada comun al origen y al destino, factor infinito: de x = 620 a x = 875 (255 m) a las 7:00:30; S1 y S2 son paradas de acceso y de salida, y a S2 se llega antes andando que en el autobus",
						"la primera consulta no da autobus; la segunda si (sube en S1 y baja en S2) y, con factor infinito, se coge: todos los tramos a pie van por P", obs,
						hayTp(q) && seg == 1 && segTp == 1 && sinTp == 0 && porCoste == 0 && l.size() == 3 && soloP(desc(l.get(0))) && desc(l.get(0)).contains("Pc_S1") && soloP(desc(l.get(2)))
								&& desc(l.get(2)).contains("Pc_S2") && t.atascados.isEmpty());
			} else {
				anota("F3", "el mismo viaje con factor 1", "se anda el viaje entero por P y queda anotado como andar por coste, no como falta de transporte publico", obs,
						!hayTp(q) && seg == 1 && segTp == 1 && sinTp == 0 && porCoste == 1 && l.size() == 1 && soloP(desc(l.get(0))) && t.atascados.isEmpty());
			}
		} finally {
			RaptorPorP.FACTOR_ANDAR = antes;
		}
	}

	/**
	 * Regla «no se coge el autobus si con el se anda lo mismo o mas que yendo a pie», con factor infinito para que la
	 * decision no dependa del coste. El viaje corto es el de F2: con el autobus se anda hasta S1 y desde S2, mas que
	 * los 255 m del viaje. El largo es el de T2 (2750 m): con el autobus se anda mucho menos.
	 */
	private static void seAndaMas() {
		Config c = cfgTp("PV2_se_anda_mas");
		Scenario s = escenario(c);
		CasosMinimosP.ConectoresDef d = tablaV();
		lineas(s, d);
		Person corto = persona(s, "f4", "pt", "VE2", 620, 0, "VE3", 875, 0, 7 * 3600 + 30);
		Person largo = persona(s, "f5", "pt", "VE0", 125, 0, "VE11", 2875, 0, 7 * 3600);
		long mas0 = RaptorPorP.A_PIE_PORQUE_SE_ANDA_MAS.get();
		long porCoste0 = RaptorPorP.A_PIE_POR_COSTE.get();
		double antes = RaptorPorP.FACTOR_ANDAR;
		boolean reglaAntes = RaptorPorP.SIN_AUTOBUS_SI_SE_ANDA_MAS;
		RaptorPorP.FACTOR_ANDAR = Double.POSITIVE_INFINITY;
		RaptorPorP.SIN_AUTOBUS_SI_SE_ANDA_MAS = true;
		try {
			ModuloP m = modulo(s, d, ModuloP.Opciones.porDefecto());
			CasosMinimosP.Traza t = correr(s, m, null);
			long mas = RaptorPorP.A_PIE_PORQUE_SE_ANDA_MAS.get() - mas0;
			long porCoste = RaptorPorP.A_PIE_POR_COSTE.get() - porCoste0;
			List<Leg> l = tramos(corto);
			anota("F4", "regla de andar mas, factor infinito: el viaje de F2 (255 m), en el que con el autobus se anda mas que yendo a pie",
					"no se coge el autobus: se anda el viaje entero por P y queda anotado como andar porque se anda mas, no por coste",
					resumen(corto) + " a_pie_porque_se_anda_mas=" + mas + " a_pie_por_coste=" + porCoste,
					!hayTp(corto) && mas == 1 && porCoste == 0 && l.size() == 1 && soloP(desc(l.get(0))) && t.atascados.isEmpty());
			anota("F5", "la misma regla en un viaje de 2750 m, en el que con el autobus se anda menos", "va en autobus: la regla no lo toca",
					resumen(largo) + " a_pie_porque_se_anda_mas=" + mas, hayTp(largo) && mas == 1);
		} finally {
			RaptorPorP.FACTOR_ANDAR = antes;
			RaptorPorP.SIN_AUTOBUS_SI_SE_ANDA_MAS = reglaAntes;
		}
	}

	/** Lista con cabecera, dos personas que estan, una que no y una linea en blanco. */
	private static void listaDePersonas() {
		String obs;
		boolean ok = false;
		try {
			Config c = cfgTp("PV2_lista");
			Scenario s = escenario(c);
			persona(s, "r1", "pt", "VE0", 125, 0, "VE1", 400, 0, 7 * 3600);
			persona(s, "r2", "pt", "VE0", 125, 0, "VE1", 400, 0, 7 * 3600);
			persona(s, "r3", "pt", "VE0", 125, 0, "VE1", 400, 0, 7 * 3600);
			java.nio.file.Path lista = java.nio.file.Files.createTempFile("retirar", ".csv");
			java.nio.file.Files.writeString(lista, "persona\r\nr1\r\n\r\nno_esta\r\n r3 \r\n");
			int antes = s.getPopulation().getPersons().size();
			int[] r = EjecutarP.retirarPersonas(s.getPopulation(), lista);
			java.nio.file.Files.delete(lista);
			obs = "antes=" + antes + " retiradas=" + r[0] + " no_estan=" + r[1] + " quedan=" + s.getPopulation().getPersons().keySet();
			ok = r[0] == 2 && r[1] == 1 && s.getPopulation().getPersons().size() == antes - 2 && s.getPopulation().getPersons().containsKey(Id.createPersonId("r2"))
					&& !s.getPopulation().getPersons().containsKey(Id.createPersonId("r1")) && !s.getPopulation().getPersons().containsKey(Id.createPersonId("r3"));
		} catch (java.io.IOException e) {
			obs = e.toString();
		}
		anota("R1", "lista de personas a retirar: cabecera, r1, una linea en blanco, una persona que no esta y r3 con espacios", "se retiran r1 y r3, queda r2 y se cuenta una que no esta", obs, ok);
	}

	private static void p12() {
		String obs;
		boolean ok = false;
		try {
			Config c = cfg("PV2_p12", false, RoutingConfigGroup.AccessEgressType.none);
			conTp(c);     // radio en linea recta por defecto: 100 m
			Scenario s = escenario(c);
			lineas(s, tablaV());
			ModuloP.preparar(s, null, null, ModuloP.Opciones.porDefecto());
			obs = "no ha fallado";
		} catch (IllegalStateException e) {
			obs = e.getMessage();
			ok = obs.contains("maxBeelineWalkConnectionDistance");
		} catch (Exception e) {
			obs = "EXCEPCION: " + e.getClass().getSimpleName() + ": " + e.getMessage();
		}
		anota("P12", "configuracion con radio en linea recta de 100 m y transbordos por P", "ModuloP.preparar falla con un mensaje claro", obs, ok);
	}
}
