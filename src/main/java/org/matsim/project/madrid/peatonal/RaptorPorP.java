package org.matsim.project.madrid.peatonal;

import ch.sbb.matsim.routing.pt.raptor.RaptorUtils;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.PlanElement;
import org.matsim.api.core.v01.population.Route;
import org.matsim.core.router.RoutingModule;
import org.matsim.core.router.RoutingRequest;
import org.matsim.facilities.Facility;
import org.matsim.pt.routes.TransitPassengerRoute;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Modulo de ruta del transporte publico que hace que todo lo que se anda en un viaje vaya por P.
 *
 * Envuelve al modulo de SwissRailRaptor sin modificarlo:
 *  - acceso y salida: los calcula el propio Raptor con su acceso intermodal (modo walk), que llama a RutaPeatonalP para
 *    cada parada candidata; asi la parada se elige con el tiempo real por P;
 *  - transbordos: el Raptor los decide con los tiempos por P cargados como minimalTransferTimes (ModuloP), pero crea
 *    el tramo en linea recta; aqui se sustituye por el camino por P entre las dos paradas;
 *  - «transbordo» que el Raptor intercala entre el acceso y la primera subida (o entre la ultima bajada y la salida):
 *    se funde con el acceso en un solo tramo, directo por P a la parada de subida (ver fundirAccesoYSalida);
 *  - viaje entero a pie: el Raptor lo decide comparando con una linea recta; aqui se le quita esa decision
 *    (directWalkFactor muy alto en la configuracion) y se compara el coste del viaje en transporte publico con el de
 *    andar por P (coste = tiempo por el coste marginal de andar, por FACTOR_ANDAR). Solo se anda el viaje entero si
 *    el origen y el destino estan a menos del tope en linea recta;
 *  - andar de parada en parada: si una parada esta cerca del origen y del destino, el Raptor puede dar como mejor
 *    «ruta» ir andando a esa parada y seguir andando, sin autobus. Eso no significa que no haya autobus. Por eso, si
 *    la primera consulta no trae ningun tramo de transporte publico y hay paradas en los dos extremos, se repite
 *    obligando a buscar un autobus (ver {@link BuscadorParadasP}); la ruta que salga se compara con andar por P como
 *    cualquier otra. Solo queda como «sin transporte publico» el viaje que tampoco tiene ruta en la segunda consulta;
 *  - autobus con el que se anda mas: con un factor alto, un viaje corto puede salir en autobus andando hasta una parada
 *    y volviendo desde otra mas de lo que se andaria yendo a pie. Con SIN_AUTOBUS_SI_SE_ANDA_MAS, si la suma de los
 *    tiempos de los tramos a pie del viaje en transporte publico (acceso, transbordos y salida, por P) es igual o mayor
 *    que el tiempo de andar el viaje entero por P, se anda el viaje entero;
 *  - no hay tramos en linea recta: si un tramo a pie no tiene camino por P, o no hay transporte publico y el viaje
 *    no se puede andar (sin camino o por encima del tope), el viaje se marca como inviable ({@link SinCaminoP}).
 */
public final class RaptorPorP implements RoutingModule {

	public static final AtomicLong VIAJES = new AtomicLong();
	public static final AtomicLong CON_TP = new AtomicLong();
	public static final AtomicLong A_PIE_POR_COSTE = new AtomicLong();
	public static final AtomicLong A_PIE_SIN_TP = new AtomicLong();
	public static final AtomicLong TRANSBORDOS = new AtomicLong();
	public static final AtomicLong TRANSBORDOS_JUNTO_AL_ACCESO = new AtomicLong();
	public static final AtomicLong ACCESOS_RECALCULADOS = new AtomicLong();
	public static final AtomicLong MISMA_PARADA = new AtomicLong();
	public static final AtomicLong TRAMOS_SIN_RUTA_P = new AtomicLong();
	public static final AtomicLong SIN_TP_Y_SUPERA_TOPE = new AtomicLong();
	public static final AtomicLong SIN_TP_NI_CAMINO = new AtomicLong();
	public static final AtomicLong CON_TP_Y_ANDAR_POR_ENCIMA_DEL_TOPE = new AtomicLong();
	/** de los anteriores, los que caben en linea recta pero no por el camino de P */
	public static final AtomicLong CON_TP_Y_ANDAR_SOBRE_EL_TOPE_SOLO_POR_P = new AtomicLong();
	public static final AtomicLong SIN_TP_Y_SUPERA_TOPE_SOLO_POR_P = new AtomicLong();
	/** viajes sin ruta de transporte publico porque no hay ninguna parada dentro del tope en el origen o en el destino */
	public static final AtomicLong SIN_TP_POR_FALTA_DE_PARADAS = new AtomicLong();
	/** tramos a pie de un viaje en transporte publico que superan el tope por P: debe ser 0 */
	public static final AtomicLong TRAMOS_DE_TP_SOBRE_EL_TOPE = new AtomicLong();
	/** viajes en los que la primera consulta no dio autobus habiendo paradas en los dos extremos, y se repitio */
	public static final AtomicLong SEGUNDAS_CONSULTAS = new AtomicLong();
	/** de los anteriores, los que tienen ruta de autobus en la segunda consulta */
	public static final AtomicLong SEGUNDAS_CONSULTAS_CON_TP = new AtomicLong();
	/**
	 * Andar el viaje entero gana al transporte publico solo si FACTOR_ANDAR * coste de andar < coste del transporte
	 * publico. Con 1 es la comparacion de costes sin mas; con un valor alto, casi nunca se anda si hay ruta; con
	 * infinito, nunca: solo anda el viaje entero quien no tiene ruta de transporte publico.
	 */
	public static volatile double FACTOR_ANDAR = 1.0;
	/** con true, no se coge el transporte publico si con el se anda (en tiempo, por P) lo mismo o mas que yendo a pie */
	public static volatile boolean SIN_AUTOBUS_SI_SE_ANDA_MAS = false;
	/** viajes que se andan enteros por la regla anterior */
	public static final AtomicLong A_PIE_PORQUE_SE_ANDA_MAS = new AtomicLong();
	/** si no es null, se anota una linea por viaje enrutado: persona, salida, linea recta, costes y decision */
	public static volatile ConcurrentLinkedQueue<String> DECISIONES = null;
	public static final String CABECERA_DECISIONES = "persona\tsalida_s\trecta_m\thay_tp\tcoste_tp\tt_andar_s\td_andar_m\tcoste_andar\tdecision\tparadas_acceso\tparadas_salida\tconsulta\tlineas\tsube\tbaja\tt_tp_s\tandado_tp_s";
	/** solo para la prueba P7b de CasosMinimosP: con false se deja el viaje como lo da el Raptor, sin fundir el acceso */
	public static volatile boolean FUNDIR = true;

	private final RoutingModule raptor;
	private final RutaPeatonalP andar;
	private final ModuloP modulo;
	private final TransitSchedule horario;
	private final double costeAndarPorS;

	public RaptorPorP(RoutingModule raptor, RutaPeatonalP andar, ModuloP modulo, TransitSchedule horario, double costeAndarPorS) {
		this.raptor = raptor;
		this.andar = andar;
		this.modulo = modulo;
		this.horario = horario;
		this.costeAndarPorS = costeAndarPorS;
	}

	@Override
	public List<? extends PlanElement> calcRoute(RoutingRequest r) {
		VIAJES.incrementAndGet();
		BuscadorParadasP.reiniciaUltimas();
		List<? extends PlanElement> base = raptor.calcRoute(r);
		int[] paradas = BuscadorParadasP.ultimas();
		boolean hayTp = llevaTp(base);
		int consulta = 1;
		if (!hayTp && paradas[0] > 0 && paradas[1] > 0) {
			// el Raptor prefiere andar de parada en parada, o no hay servicio: se le obliga a buscar un autobus
			consulta = 2;
			SEGUNDAS_CONSULTAS.incrementAndGet();
			BuscadorParadasP.soloAutobus(true);
			List<? extends PlanElement> otra;
			try {
				otra = raptor.calcRoute(r);
			} finally {
				BuscadorParadasP.soloAutobus(false);
			}
			if (llevaTp(otra)) {
				SEGUNDAS_CONSULTAS_CON_TP.incrementAndGet();
				base = otra;
				hayTp = true;
			}
		}
		paradas = new int[] {paradas[0], paradas[1], consulta};
		double recta = RutaPeatonalP.recta(r.getFromFacility(), r.getToFacility());
		// el tope se mide por el camino de P; la linea recta solo sirve para descartar pronto (el camino nunca es mas corto)
		double tope = andar.topeAPieM();
		boolean dentroDelTope = recta <= tope;
		if (!hayTp) {
			if (paradas[0] == 0 || paradas[1] == 0) {
				SIN_TP_POR_FALTA_DE_PARADAS.incrementAndGet();
			}
			if (!dentroDelTope) {
				SIN_TP_Y_SUPERA_TOPE.incrementAndGet();
				anota(r, recta, null, Double.NaN, null, "inviable_sin_tp_y_supera_el_tope", paradas, Double.NaN);
				return SinCaminoP.lista(r.getPerson(), r.getFromFacility(), r.getToFacility(), r.getDepartureTime(), SinCaminoP.SIN_TP_Y_SUPERA_TOPE);
			}
			Leg directo = andar.tramoPorP(r.getFromFacility(), r.getToFacility(), r.getDepartureTime());
			if (directo == null) {
				SIN_TP_NI_CAMINO.incrementAndGet();
				anota(r, recta, null, Double.NaN, null, "inviable_sin_tp_ni_camino_por_P", paradas, Double.NaN);
				return SinCaminoP.lista(r.getPerson(), r.getFromFacility(), r.getToFacility(), r.getDepartureTime(), SinCaminoP.SIN_TP_NI_CAMINO);
			}
			if (directo.getRoute().getDistance() > tope) {
				SIN_TP_Y_SUPERA_TOPE.incrementAndGet();
				SIN_TP_Y_SUPERA_TOPE_SOLO_POR_P.incrementAndGet();
				anota(r, recta, null, Double.NaN, directo, "inviable_sin_tp_y_supera_el_tope", paradas, Double.NaN);
				return SinCaminoP.lista(r.getPerson(), r.getFromFacility(), r.getToFacility(), r.getDepartureTime(), SinCaminoP.SIN_TP_Y_SUPERA_TOPE);
			}
			A_PIE_SIN_TP.incrementAndGet();
			anota(r, recta, null, Double.NaN, directo, "a_pie_sin_tp", paradas, Double.NaN);
			return lista(directo);
		}
		double costeTp = Double.NaN;
		for (PlanElement pe : base) {
			if (pe instanceof Leg l) {
				Object c = l.getAttributes().getAttribute(RaptorUtils.TOTAL_ROUTE_COST_ATTR_NAME);
				if (c instanceof Double d) {
					costeTp = d;
					break;
				}
			}
		}
		// andar no puede costar menos que la linea recta a la velocidad en llano: si ni asi gana, no se calcula
		// (salvo que se esten registrando las decisiones, para poder evaluar otros factores despues)
		Leg directo = null;
		if (!dentroDelTope) {
			CON_TP_Y_ANDAR_POR_ENCIMA_DEL_TOPE.incrementAndGet();
		} else if (!Double.isNaN(costeTp) && (DECISIONES != null || FACTOR_ANDAR * recta / andar.velocidadLlano() * costeAndarPorS < costeTp)) {
			directo = andar.tramoPorP(r.getFromFacility(), r.getToFacility(), r.getDepartureTime());
			if (directo != null && directo.getRoute().getDistance() > tope) {
				dentroDelTope = false;
				CON_TP_Y_ANDAR_POR_ENCIMA_DEL_TOPE.incrementAndGet();
				CON_TP_Y_ANDAR_SOBRE_EL_TOPE_SOLO_POR_P.incrementAndGet();
			} else if (directo != null && FACTOR_ANDAR * directo.getTravelTime().seconds() * costeAndarPorS < costeTp) {
				A_PIE_POR_COSTE.incrementAndGet();
				anota(r, recta, base, costeTp, directo, "a_pie_por_coste", paradas, Double.NaN);
				return lista(directo);
			}
		}
		if (FUNDIR) {
			base = fundirAccesoYSalida(base, r);
		}
		// sustituir los tramos walk que no van por P
		List<PlanElement> o = new ArrayList<>(base.size());
		boolean saltarActividad = false;
		for (int i = 0; i < base.size(); i++) {
			PlanElement pe = base.get(i);
			if (saltarActividad && pe instanceof Activity) {
				saltarActividad = false;
				continue;
			}
			if (!(pe instanceof Leg l) || !TransportMode.walk.equals(l.getMode()) || vaPorP(l)) {
				o.add(pe);
				continue;
			}
			Leg antes = tramoVecino(base, i, -1);
			Leg despues = tramoVecino(base, i, +1);
			Facility de = extremo(antes, true, r.getFromFacility());
			Facility a = extremo(despues, false, r.getToFacility());
			if (de == null || a == null) {
				// no se sabe de que parada a que parada va: no se puede llevar por P y no se admite la linea recta
				TRAMOS_SIN_RUTA_P.incrementAndGet();
				CON_TP.incrementAndGet();
				anota(r, recta, base, costeTp, directo, dentroDelTope ? "tp" : "tp_por_encima_del_tope", paradas, Double.NaN);
				return SinCaminoP.lista(r.getPerson(), r.getFromFacility(), r.getToFacility(), r.getDepartureTime(), SinCaminoP.TRANSBORDO_SIN_CAMINO);
			}
			boolean tpAntes0 = antes != null && antes.getRoute() instanceof TransitPassengerRoute;
			boolean tpDespues0 = despues != null && despues.getRoute() instanceof TransitPassengerRoute;
			if (antes != null && despues != null && !(tpAntes0 && tpDespues0) && mismoAncla(de, a) && l.getRoute() != null) {
				// «Transbordo» de 0 m que el Raptor intercala entre el acceso intermodal y la subida (o entre la bajada y la
				// salida) en la misma parada: se quita, con su actividad de intercambio, y se ajusta el enlace del tramo a pie
				if (!tpAntes0) {
					antes.getRoute().setEndLinkId(l.getRoute().getEndLinkId());
					if (!o.isEmpty() && o.get(o.size() - 1) instanceof Activity) {
						o.remove(o.size() - 1);
					}
				} else {
					despues.getRoute().setStartLinkId(l.getRoute().getStartLinkId());
					saltarActividad = true;
				}
				MISMA_PARADA.incrementAndGet();
				continue;
			}
			double salida = l.getDepartureTime().isDefined() ? l.getDepartureTime().seconds() : r.getDepartureTime();
			Leg nuevo = andar.tramoPorP(de, a, salida);
			if (nuevo == null) {
				TRAMOS_SIN_RUTA_P.incrementAndGet();
				CON_TP.incrementAndGet();
				anota(r, recta, base, costeTp, directo, dentroDelTope ? "tp" : "tp_por_encima_del_tope", paradas, Double.NaN);
				return SinCaminoP.lista(r.getPerson(), r.getFromFacility(), r.getToFacility(), r.getDepartureTime(), SinCaminoP.TRANSBORDO_SIN_CAMINO);
			}
			// los enlaces de inicio y fin del tramo se conservan: son los que espera el resto del plan
			if (l.getRoute() != null) {
				nuevo.getRoute().setStartLinkId(l.getRoute().getStartLinkId());
				nuevo.getRoute().setEndLinkId(l.getRoute().getEndLinkId());
			}
			l.getAttributes().getAsMap().forEach((k, v) -> nuevo.getAttributes().putAttribute(k, v));
			boolean tpAntes = antes != null && antes.getRoute() instanceof TransitPassengerRoute;
			boolean tpDespues = despues != null && despues.getRoute() instanceof TransitPassengerRoute;
			if (tpAntes && tpDespues) {
				TRANSBORDOS.incrementAndGet();
			} else if (antes == null || despues == null) {
				ACCESOS_RECALCULADOS.incrementAndGet();
			} else {
				TRANSBORDOS_JUNTO_AL_ACCESO.incrementAndGet();
			}
			o.add(nuevo);
		}
		// lo que se anda en el viaje en transporte publico, ya por P: acceso, transbordos y salida
		double andado = 0;
		for (PlanElement pe : o) {
			if (pe instanceof Leg l && TransportMode.walk.equals(l.getMode()) && l.getTravelTime().isDefined()) {
				andado += l.getTravelTime().seconds();
			}
		}
		// andar el viaje entero no puede tardar menos que la linea recta a la velocidad en llano: si ni asi se anda mas, no se calcula
		if (SIN_AUTOBUS_SI_SE_ANDA_MAS && dentroDelTope && andado >= recta / andar.velocidadLlano()) {
			if (directo == null) {
				directo = andar.tramoPorP(r.getFromFacility(), r.getToFacility(), r.getDepartureTime());
				if (directo != null && directo.getRoute().getDistance() > tope) {
					dentroDelTope = false;
					CON_TP_Y_ANDAR_POR_ENCIMA_DEL_TOPE.incrementAndGet();
					CON_TP_Y_ANDAR_SOBRE_EL_TOPE_SOLO_POR_P.incrementAndGet();
				}
			}
			if (directo != null && dentroDelTope && andado >= directo.getTravelTime().seconds()) {
				A_PIE_PORQUE_SE_ANDA_MAS.incrementAndGet();
				anota(r, recta, base, costeTp, directo, "a_pie_se_anda_mas", paradas, andado);
				return lista(directo);
			}
		}
		anota(r, recta, base, costeTp, directo, dentroDelTope ? "tp" : "tp_por_encima_del_tope", paradas, andado);
		CON_TP.incrementAndGet();
		for (PlanElement pe : o) {
			if (pe instanceof Leg l && TransportMode.walk.equals(l.getMode()) && l.getRoute() != null && l.getRoute().getDistance() > modulo.opciones().topeAccesoM()) {
				TRAMOS_DE_TP_SOBRE_EL_TOPE.incrementAndGet();
			}
		}
		return o;
	}

	/**
	 * Funde en un solo tramo, directo por P, todo lo que se anda antes de la primera subida y despues de la ultima bajada.
	 *
	 * Con acceso intermodal, SwissRailRaptor permite un «transbordo» a pie nada mas llegar a la primera parada
	 * (SwissRailRaptorCore.calcLeastCostRoute, «allow transfering from the initial stop»). Para decidirlo compara el coste
	 * de llegar a la parada T desde una vecina S, sin espera, con el de llegar directamente a T, al que ha sumado la espera
	 * hasta la salida siguiente: gana casi siempre la vecina, y el viaje sale como acceso a S + tramo de S a T + subida en
	 * T. Como los tiempos de acceso y de transbordo son caminos minimos por P, ir directamente a T nunca tarda mas; por eso
	 * aqui se sustituyen esos tramos por uno solo. El plan no pierde su conexion: se llega igual o antes.
	 */
	private List<? extends PlanElement> fundirAccesoYSalida(List<? extends PlanElement> base, RoutingRequest r) {
		int p = -1;
		int q = -1;
		for (int i = 0; i < base.size(); i++) {
			if (base.get(i) instanceof Leg l && l.getRoute() instanceof TransitPassengerRoute) {
				if (p < 0) {
					p = i;
				}
				q = i;
			}
		}
		if (p < 0) {
			return base;
		}
		TransitPassengerRoute primera = (TransitPassengerRoute) ((Leg) base.get(p)).getRoute();
		TransitPassengerRoute ultima = (TransitPassengerRoute) ((Leg) base.get(q)).getRoute();
		Leg acceso = fundido(base, 0, p, r.getFromFacility(), horario.getFacilities().get(primera.getAccessStopId()), r.getDepartureTime());
		Leg salida = fundido(base, q + 1, base.size(), horario.getFacilities().get(ultima.getEgressStopId()), r.getToFacility(), r.getDepartureTime());
		if (acceso == null && salida == null) {
			return base;
		}
		List<PlanElement> o = new ArrayList<>(base.size());
		if (acceso != null) {
			o.add(acceso);
			if (base.get(p - 1) instanceof Activity) {
				o.add(base.get(p - 1));
			}
		} else {
			for (int i = 0; i < p; i++) {
				o.add(base.get(i));
			}
		}
		for (int i = p; i <= q; i++) {
			o.add(base.get(i));
		}
		if (salida != null) {
			if (base.get(q + 1) instanceof Activity) {
				o.add(base.get(q + 1));
			}
			o.add(salida);
		} else {
			for (int i = q + 1; i < base.size(); i++) {
				o.add(base.get(i));
			}
		}
		return o;
	}

	/** tramo unico por P que sustituye a los tramos walk de base[ini, fin), o null si no hay nada que fundir */
	private Leg fundido(List<? extends PlanElement> base, int ini, int fin, Facility de, Facility a, double salidaDelViaje) {
		Leg primero = null;
		Leg ultimo = null;
		int tramos = 0;
		double suma = 0;
		for (int i = ini; i < fin; i++) {
			if (base.get(i) instanceof Leg l) {
				if (!TransportMode.walk.equals(l.getMode()) || l.getTravelTime().isUndefined()) {
					return null;
				}
				if (primero == null) {
					primero = l;
				}
				ultimo = l;
				tramos++;
				suma += l.getTravelTime().seconds();
			}
		}
		if (tramos < 2 || de == null || a == null) {
			return null;
		}
		double salida = primero.getDepartureTime().isDefined() ? primero.getDepartureTime().seconds() : salidaDelViaje;
		Leg nuevo = andar.tramoPorP(de, a, salida);
		if (nuevo == null || nuevo.getTravelTime().seconds() > suma + 2.0 || nuevo.getRoute().getDistance() > modulo.opciones().topeAccesoM()) {
			// sin camino directo por P, mas largo que lo planificado (no deberia) o por encima del tope: se deja como lo dio el Raptor
			return null;
		}
		if (primero.getRoute() != null && primero.getRoute().getStartLinkId() != null) {
			nuevo.getRoute().setStartLinkId(primero.getRoute().getStartLinkId());
		}
		if (ultimo.getRoute() != null && ultimo.getRoute().getEndLinkId() != null) {
			nuevo.getRoute().setEndLinkId(ultimo.getRoute().getEndLinkId());
		}
		primero.getAttributes().getAsMap().forEach((k, v) -> nuevo.getAttributes().putAttribute(k, v));
		ACCESOS_RECALCULADOS.incrementAndGet();
		return nuevo;
	}

	/**
	 * Punto donde termina el tramo anterior (fin = true) o donde empieza el siguiente (fin = false): la parada de bajada
	 * o de subida si es un tramo de transporte publico; la parada del ancla si es un tramo a pie por P que acaba o empieza
	 * en un ancla; el extremo del viaje si no hay tramo vecino.
	 */
	private Facility extremo(Leg vecino, boolean fin, Facility delViaje) {
		if (vecino == null) {
			return delViaje;
		}
		if (vecino.getRoute() instanceof TransitPassengerRoute tp) {
			return horario.getFacilities().get(fin ? tp.getEgressStopId() : tp.getAccessStopId());
		}
		if (vaPorP(vecino)) {
			String d = vecino.getRoute().getRouteDescription().trim();
			int k = fin ? d.lastIndexOf(' ') : d.indexOf(' ');
			String id = k < 0 ? d : (fin ? d.substring(k + 1) : d.substring(0, k));
			return modulo.paradaDeEnlaceDeApoyo(id);
		}
		return null;
	}

	/** dos paradas en el mismo punto de P (misma ancla) */
	private boolean mismoAncla(Facility de, Facility a) {
		if (!(de instanceof TransitStopFacility x) || !(a instanceof TransitStopFacility y)) {
			return false;
		}
		int ex = modulo.conectores().enlaceDeParada(x.getId().toString());
		return ex >= 0 && ex == modulo.conectores().enlaceDeParada(y.getId().toString());
	}

	private static boolean llevaTp(List<? extends PlanElement> base) {
		if (base != null) {
			for (PlanElement pe : base) {
				if (pe instanceof Leg l && l.getRoute() instanceof TransitPassengerRoute) {
					return true;
				}
			}
		}
		return false;
	}

	private static boolean vaPorP(Leg l) {
		Route rt = l.getRoute();
		return rt != null && rt.getRouteDescription() != null && !rt.getRouteDescription().isEmpty() && !(rt instanceof TransitPassengerRoute);
	}

	private static Leg tramoVecino(List<? extends PlanElement> base, int i, int paso) {
		for (int k = i + paso; k >= 0 && k < base.size(); k += paso) {
			if (base.get(k) instanceof Leg l) {
				return l;
			}
		}
		return null;
	}

	/** tp: la ruta de transporte publico con la que se compara (la del Raptor, antes de pasar sus tramos a pie a P), o null */
	private void anota(RoutingRequest r, double recta, List<? extends PlanElement> tp, double costeTp, Leg andando, String decision, int[] paradas, double andado) {
		ConcurrentLinkedQueue<String> q = DECISIONES;
		if (q == null) {
			return;
		}
		double t = andando == null ? Double.NaN : andando.getTravelTime().seconds();
		StringBuilder lineas = new StringBuilder();
		String sube = "";
		String baja = "";
		double tTp = 0;
		if (tp != null) {
			for (PlanElement pe : tp) {
				if (pe instanceof Leg l) {
					tTp += l.getTravelTime().isDefined() ? l.getTravelTime().seconds() : 0;
					if (l.getRoute() instanceof TransitPassengerRoute pr) {
						lineas.append(lineas.length() > 0 ? "|" : "").append(pr.getLineId());
						sube = sube.isEmpty() ? pr.getAccessStopId().toString() : sube;
						baja = pr.getEgressStopId().toString();
					}
				}
			}
		}
		q.add(String.format(Locale.ROOT, "%s\t%.0f\t%.0f\t%d\t%.4f\t%.0f\t%.0f\t%.4f\t%s\t%d\t%d\t%d\t%s\t%s\t%s\t%.0f\t%.0f", r.getPerson() == null ? "" : r.getPerson().getId(), r.getDepartureTime(), recta,
				tp != null ? 1 : 0, costeTp, t, andando == null ? Double.NaN : andando.getRoute().getDistance(), t * costeAndarPorS, decision, paradas[0], paradas[1], paradas[2],
				lineas, sube, baja, tp == null ? Double.NaN : tTp, andado));
	}

	private static List<PlanElement> lista(Leg l) {
		List<PlanElement> o = new ArrayList<>(1);
		o.add(l);
		return o;
	}
}
