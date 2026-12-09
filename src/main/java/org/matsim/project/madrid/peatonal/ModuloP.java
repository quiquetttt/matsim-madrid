package org.matsim.project.madrid.peatonal;

import ch.sbb.matsim.routing.pt.raptor.RaptorIntermodalAccessEgress;
import ch.sbb.matsim.routing.pt.raptor.RaptorStopFinder;
import ch.sbb.matsim.routing.pt.raptor.SwissRailRaptor;
import ch.sbb.matsim.routing.pt.raptor.SwissRailRaptorRoutingModule;
import com.google.inject.Inject;
import com.google.inject.Provider;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.core.config.Config;
import org.matsim.core.config.groups.RoutingConfigGroup;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.router.RoutingModule;
import org.matsim.core.utils.collections.QuadTree;
import org.matsim.pt.transitSchedule.api.MinimalTransferTimes;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Instala el andar por P: sustituye el modulo de ruta de walk por {@link RutaPeatonalP} y el de cada modo de transporte
 * publico por {@link RaptorPorP}. No cambia nada de los modos de V (car, motorcycle, bus).
 *
 * Configuracion que necesita (ver scenarios/madrid/configs/P03.xml):
 *  - walk NO esta en routing.networkModes ni en qsim.mainMode: se enruta aqui y QSim lo teletransporta;
 *  - teleportedModeParameters de walk se mantiene: da la velocidad en llano del conector;
 *  - swissRailRaptor.useIntermodalAccessEgress = true con un intermodalAccessEgress de modo walk;
 *  - transitRouter.directWalkFactor muy alto: la comparacion con andar la hace RaptorPorP con el tiempo por P;
 *  - con transbordos por P, transitRouter.maxBeelineWalkConnectionDistance = 0: asi el Raptor solo estudia los pares
 *    de paradas cargados aqui (y las paradas en el mismo punto), no los que estan cerca en linea recta.
 */
public final class ModuloP extends AbstractModule {

	/** tiempo de transbordo que se carga, con el criterio de la linea recta, cuando no hay camino por P */
	public static final double SIN_CAMINO_S = 86400.0;
	/** limite del arbol de transbordos con el criterio de la linea recta */
	private static final double LIMITE_TRANSBORDO_S = 900.0;
	/** cota de la velocidad a pie, en m/s, para acotar en linea recta los candidatos antes de mirar el tiempo por P */
	static final double V_COTA = 2.0;

	/**
	 * Opciones de P v2. topeAPieM: distancia maxima, por el camino de P, de un viaje entero a pie. topeAccesoM: lo mismo
	 * para el tramo a pie de acceso o de salida de una parada (por defecto, el mismo tope). Transbordos: por P (pares a
	 * umbralTransbordoS o menos por P) o con el criterio anterior de la linea recta. Acceso y salida: por P (paradas a
	 * umbralAccesoS o menos por P; si hay menos de 2, la mas rapida mas ampliacionAccesoS) o el buscador de SwissRailRaptor.
	 */
	public record Opciones(double escalaTiempo, double topeAPieM, boolean transbordoPorP, double umbralTransbordoS, boolean accesoPorP, double umbralAccesoS,
			double ampliacionAccesoS, double topeAccesoM) {
		/** con el mismo tope para el acceso que para el viaje entero a pie */
		public Opciones(double escalaTiempo, double topeAPieM, boolean transbordoPorP, double umbralTransbordoS, boolean accesoPorP, double umbralAccesoS, double ampliacionAccesoS) {
			this(escalaTiempo, topeAPieM, transbordoPorP, umbralTransbordoS, accesoPorP, umbralAccesoS, ampliacionAccesoS, topeAPieM);
		}

		public static Opciones porDefecto() {
			return new Opciones(1.0, 3948.0, true, 187.0, true, 970.0, 149.0);
		}

		/** las de P v1: sin tope, transbordos por linea recta y buscador de paradas de SwissRailRaptor */
		public static Opciones comoPv1() {
			return new Opciones(1.0, Double.MAX_VALUE, false, 0.0, false, 0.0, 0.0);
		}
	}

	private final GrafoP grafo;
	private final ConectoresP conectores;
	private final double vLlano;
	private final Opciones opciones;
	public String resumenTransbordos = "{}";
	/** [enlaces, nodos] de P retirados de la red del escenario al preparar */
	public int[] retirados = {0, 0};
	public final SinCaminoP sinCamino = new SinCaminoP();
	/** ancla (nodo de P) -> paradas que la comparten, y enlace de apoyo que termina en ella */
	private final Map<Integer, List<TransitStopFacility>> paradasDeAncla = new HashMap<>();
	private final Map<Integer, Integer> apoyoDeAncla = new HashMap<>();
	private QuadTree<Integer> anclasXY;

	public ModuloP(GrafoP grafo, ConectoresP conectores, double vLlano, Opciones opciones) {
		this.grafo = grafo;
		this.conectores = conectores;
		this.vLlano = vLlano;
		this.opciones = opciones;
	}

	/** Lee las tablas del SIG, construye el grafo y carga los tiempos de transbordo por P en el horario en memoria. */
	public static ModuloP preparar(Scenario sc, Path vAP, Path paradasAP, Opciones op) throws IOException {
		Config config = sc.getConfig();
		RoutingConfigGroup.TeleportedModeParams w = config.routing().getTeleportedModeParams().get(TransportMode.walk);
		if (w == null || w.getTeleportedModeSpeed() == null) {
			throw new IllegalStateException("Faltan los teleportedModeParameters de walk (velocidad en llano del conector)");
		}
		if (config.routing().getNetworkModes().contains(TransportMode.walk) || config.qsim().getMainModes().contains(TransportMode.walk)) {
			throw new IllegalStateException("walk no debe estar en networkModes ni en mainMode: lo enruta RutaPeatonalP y no se simula");
		}
		double radio = config.transitRouter().getMaxBeelineWalkConnectionDistance();
		if (op.transbordoPorP() && config.transit().isUseTransit() && radio > 0.5) {
			throw new IllegalStateException("Con transbordos por P, transitRouter.maxBeelineWalkConnectionDistance debe ser 0 y vale " + radio
					+ ": con un radio en linea recta el Raptor seguiria estudiando los pares de paradas cercanos en linea recta que el criterio por P descarta");
		}
		GrafoP g = new GrafoP(sc.getNetwork(), op.escalaTiempo());
		ConectoresP c = ConectoresP.cargar(g, vAP, paradasAP);
		ModuloP m = new ModuloP(g, c, w.getTeleportedModeSpeed(), op);
		if (config.transit().isUseTransit()) {
			m.resumenTransbordos = op.transbordoPorP() ? m.cargarTransbordosPorP(sc.getTransitSchedule(), op.umbralTransbordoS()) : m.cargarTransbordos(sc.getTransitSchedule(), radio);
		}
		m.retirados = retirarDeLaRed(sc.getNetwork());
		return m;
	}

	/**
	 * Saca de la red del escenario los enlaces que solo admiten walk y los nodos que se quedan sin enlaces. P sigue
	 * entera en el GrafoP. Asi QSim no crea un enlace de cola por cada enlace de P, que nadie va a recorrer en la
	 * simulacion. Consecuencia: output_network.xml.gz solo lleva V; la red conjunta es el archivo de entrada.
	 */
	static int[] retirarDeLaRed(Network red) {
		List<Id<Link>> fuera = new ArrayList<>();
		for (Link l : red.getLinks().values()) {
			if (l.getAllowedModes().size() == 1 && l.getAllowedModes().contains(GrafoP.MODO)) {
				fuera.add(l.getId());
			}
		}
		fuera.forEach(red::removeLink);
		List<Id<Node>> sueltos = new ArrayList<>();
		for (Node n : red.getNodes().values()) {
			if (n.getInLinks().isEmpty() && n.getOutLinks().isEmpty()) {
				sueltos.add(n.getId());
			}
		}
		sueltos.forEach(red::removeNode);
		return new int[]{fuera.size(), sueltos.size()};
	}

	/** agrupa las paradas por su ancla de P; devuelve cuantas no tienen enlace de P */
	private int indexarParadas(TransitSchedule horario) {
		paradasDeAncla.clear();
		apoyoDeAncla.clear();
		int sinP = 0;
		double x0 = Double.MAX_VALUE;
		double y0 = Double.MAX_VALUE;
		double x1 = -Double.MAX_VALUE;
		double y1 = -Double.MAX_VALUE;
		for (TransitStopFacility s : horario.getFacilities().values()) {
			int e = conectores.enlaceDeParada(s.getId().toString());
			if (e < 0) {
				sinP++;
				continue;
			}
			s.getAttributes().putAttribute("enlaceP", grafo.enlace[e].getId().toString());
			paradasDeAncla.computeIfAbsent(grafo.hasta[e], k -> new ArrayList<>()).add(s);
			apoyoDeAncla.putIfAbsent(grafo.hasta[e], e);
			x0 = Math.min(x0, s.getCoord().getX());
			y0 = Math.min(y0, s.getCoord().getY());
			x1 = Math.max(x1, s.getCoord().getX());
			y1 = Math.max(y1, s.getCoord().getY());
		}
		anclasXY = new QuadTree<>(x0 - 1, y0 - 1, Math.max(x1, x0) + 1, Math.max(y1, y0) + 1);
		for (Map.Entry<Integer, List<TransitStopFacility>> en : paradasDeAncla.entrySet()) {
			TransitStopFacility s = en.getValue().get(0);
			anclasXY.put(s.getCoord().getX(), s.getCoord().getY(), en.getKey());
		}
		return sinP;
	}

	/**
	 * Criterio de P v1: tiempo de transbordo por P entre cada par de paradas a menos de `radio` m en linea recta (el
	 * mismo conjunto de candidatos que usa el Raptor), cargado como minimalTransferTimes. Sin camino por P: SIN_CAMINO_S.
	 */
	public String cargarTransbordos(TransitSchedule horario, double radio) {
		int sinP = indexarParadas(horario);
		MinimalTransferTimes mtt = horario.getMinimalTransferTimes();
		GrafoP.Trabajo w = grafo.trabajo(false);
		long pares = 0;
		long sinCaminoP = 0;
		int paradas = 0;
		for (Map.Entry<Integer, List<TransitStopFacility>> en : paradasDeAncla.entrySet()) {
			paradas += en.getValue().size();
			TransitStopFacility a0 = en.getValue().get(0);
			List<Integer> cerca = new ArrayList<>();
			for (Integer otro : anclasXY.getDisk(a0.getCoord().getX(), a0.getCoord().getY(), radio)) {
				if (!otro.equals(en.getKey())) {
					cerca.add(otro);
				}
			}
			if (cerca.isEmpty()) {
				continue;
			}
			w.iniciar();
			w.fuente(en.getKey(), 0, 0.0);
			w.correr(LIMITE_TRANSBORDO_S, -1, 0, -1, 0);
			for (Integer otro : cerca) {
				int s = w.mejor(otro, GrafoP.CAPAS_TODAS);
				double t = s >= 0 ? Math.ceil(w.dist[s]) : SIN_CAMINO_S;
				for (TransitStopFacility a : en.getValue()) {
					for (TransitStopFacility b : paradasDeAncla.get(otro)) {
						mtt.set(a.getId(), b.getId(), t);
						pares++;
						if (s < 0) {
							sinCaminoP++;
						}
					}
				}
			}
		}
		w.clave = Long.MIN_VALUE;
		return "{\"criterio\":\"recta\",\"paradas_con_enlace_P\":" + paradas + ",\"paradas_sin_enlace_P\":" + sinP + ",\"anclas\":" + paradasDeAncla.size() + ",\"radio_m\":" + radio
				+ ",\"pares_con_tiempo_por_P\":" + pares + ",\"pares_sin_camino_por_P\":" + sinCaminoP + "}";
	}

	/**
	 * Criterio de P v2: todos los pares de paradas con tiempo por P, con las esperas medias de los cruces, de `umbral`
	 * segundos o menos, cargados como minimalTransferTimes. Un par sin camino por P en ese tiempo no es candidato.
	 * Las paradas que comparten ancla estan en el mismo punto de P: tiempo 0. Para comparar, cuenta tambien los pares a
	 * 100 m o menos en linea recta (el criterio anterior) que entran y que se quedan fuera.
	 */
	public String cargarTransbordosPorP(TransitSchedule horario, double umbral) {
		int sinP = indexarParadas(horario);
		MinimalTransferTimes mtt = horario.getMinimalTransferTimes();
		GrafoP.Trabajo w = grafo.trabajo(false);
		long pares = 0;
		long paresMismaAncla = 0;
		long dentroDe100 = 0;
		long masDe100 = 0;
		long rectaSinP = 0;
		double sumaT = 0;
		int paradas = 0;
		for (Map.Entry<Integer, List<TransitStopFacility>> en : paradasDeAncla.entrySet()) {
			List<TransitStopFacility> aqui = en.getValue();
			paradas += aqui.size();
			for (TransitStopFacility a : aqui) {
				for (TransitStopFacility b : aqui) {
					if (a != b) {
						mtt.set(a.getId(), b.getId(), 0.0);
						paresMismaAncla++;
					}
				}
			}
			TransitStopFacility a0 = aqui.get(0);
			Collection<Integer> cerca = anclasXY.getDisk(a0.getCoord().getX(), a0.getCoord().getY(), Math.max(100.0, umbral * V_COTA));
			if (cerca.size() <= 1) {
				continue;
			}
			w.iniciar();
			w.fuente(en.getKey(), 0, 0.0);
			w.correr(umbral, -1, 0, -1, 0);
			for (Integer otro : cerca) {
				if (otro.equals(en.getKey())) {
					continue;
				}
				List<TransitStopFacility> alli = paradasDeAncla.get(otro);
				TransitStopFacility b0 = alli.get(0);
				double recta = Math.hypot(a0.getCoord().getX() - b0.getCoord().getX(), a0.getCoord().getY() - b0.getCoord().getY());
				int s = w.mejor(otro, GrafoP.CAPAS_TODAS);
				long n = (long) aqui.size() * alli.size();
				if (s < 0) {
					if (recta <= 100.0) {
						rectaSinP += n;
					}
					continue;
				}
				double t = Math.ceil(w.dist[s]);
				for (TransitStopFacility a : aqui) {
					for (TransitStopFacility b : alli) {
						mtt.set(a.getId(), b.getId(), t);
					}
				}
				pares += n;
				sumaT += t * n;
				if (recta <= 100.0) {
					dentroDe100 += n;
				} else {
					masDe100 += n;
				}
			}
		}
		w.clave = Long.MIN_VALUE;
		return "{\"criterio\":\"P\",\"umbral_s\":" + umbral + ",\"paradas_con_enlace_P\":" + paradas + ",\"paradas_sin_enlace_P\":" + sinP + ",\"anclas\":" + paradasDeAncla.size()
				+ ",\"pares_por_P\":" + pares + ",\"pares_en_la_misma_ancla\":" + paresMismaAncla + ",\"tiempo_medio_s\":" + (pares == 0 ? 0 : Math.round(sumaT / pares * 10.0) / 10.0)
				+ ",\"pares_por_P_a_100_m_o_menos_en_linea_recta\":" + dentroDe100 + ",\"pares_por_P_a_mas_de_100_m_en_linea_recta\":" + masDe100
				+ ",\"pares_a_100_m_o_menos_en_linea_recta_que_quedan_fuera\":" + rectaSinP + "}";
	}

	/**
	 * Parada cuyo ancla es un extremo del enlace de apoyo dado (Pc_..._0_f o Pc_..._0_b), o null. Todas las paradas que
	 * comparten ancla estan en el mismo punto de P, asi que sirve cualquiera de ellas.
	 */
	public TransitStopFacility paradaDeEnlaceDeApoyo(String idEnlace) {
		int e = grafo.indice(Id.createLinkId(idEnlace));
		if (e < 0) {
			return null;
		}
		List<TransitStopFacility> s = grafo.nodo[grafo.hasta[e]].getId().toString().startsWith("Pa_") ? paradasDeAncla.get(grafo.hasta[e]) : null;
		if (s == null && grafo.nodo[grafo.desde[e]].getId().toString().startsWith("Pa_")) {
			s = paradasDeAncla.get(grafo.desde[e]);
		}
		return s == null ? null : s.get(0);
	}

	/** anclas de parada a menos de `radio` m en linea recta */
	Collection<Integer> anclasCerca(double x, double y, double radio) {
		return anclasXY == null ? List.of() : anclasXY.getDisk(x, y, radio);
	}

	int anclas() {
		return paradasDeAncla.size();
	}

	List<TransitStopFacility> paradasDe(int ancla) {
		return paradasDeAncla.get(ancla);
	}

	/** punto de P de un ancla: el final de su enlace de apoyo, sin conector */
	ConectoresP.Punto puntoDeAncla(int ancla) {
		return new ConectoresP.Punto(apoyoDeAncla.get(ancla), 1.0, 0.0, "parada");
	}

	public GrafoP grafo() {
		return grafo;
	}

	public ConectoresP conectores() {
		return conectores;
	}

	public Opciones opciones() {
		return opciones;
	}

	public RutaPeatonalP nuevaRuta() {
		return new RutaPeatonalP(grafo, conectores, vLlano, opciones.topeAPieM());
	}

	@Override
	public void install() {
		final ModuloP yo = this;
		addRoutingModuleBinding(TransportMode.walk).toProvider(new Provider<RoutingModule>() {
			@Override
			public RoutingModule get() {
				return yo.nuevaRuta();
			}
		});
		addControllerListenerBinding().toInstance(sinCamino);
		if (getConfig().transit().isUseTransit()) {
			for (String modo : getConfig().transit().getTransitModes()) {
				addRoutingModuleBinding(modo).toProvider(new ProveedorTp(yo));
			}
			if (opciones.accesoPorP()) {
				bind(RaptorStopFinder.class).toProvider(new ProveedorBuscador(yo));
			}
		}
	}

	private static final class ProveedorBuscador implements Provider<RaptorStopFinder> {
		private final ModuloP m;
		@Inject
		private RaptorIntermodalAccessEgress intermodal;
		@Inject
		private Config config;

		ProveedorBuscador(ModuloP m) {
			this.m = m;
		}

		@Override
		public RaptorStopFinder get() {
			return new BuscadorParadasP(m, intermodal, config);
		}
	}

	private static final class ProveedorTp implements Provider<RoutingModule> {
		private final ModuloP m;
		@Inject
		private Provider<SwissRailRaptor> raptor;
		@Inject
		private Scenario escenario;

		ProveedorTp(ModuloP m) {
			this.m = m;
		}

		@Override
		public RoutingModule get() {
			RutaPeatonalP andar = m.nuevaRuta();
			// si el Raptor no encuentra ruta devuelve null: el viaje entero a pie lo decide RaptorPorP
			RoutingModule base = new SwissRailRaptorRoutingModule(raptor.get(), escenario.getTransitSchedule(), escenario.getNetwork(), r -> null);
			double perf = escenario.getConfig().scoring().getPerforming_utils_hr() / 3600.0;
			double coste = -(escenario.getConfig().scoring().getModes().get(TransportMode.walk).getMarginalUtilityOfTraveling() / 3600.0 - perf);
			return new RaptorPorP(base, andar, m, escenario.getTransitSchedule(), coste);
		}
	}
}
