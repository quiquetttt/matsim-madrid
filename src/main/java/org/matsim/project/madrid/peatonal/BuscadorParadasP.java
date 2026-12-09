package org.matsim.project.madrid.peatonal;

import ch.sbb.matsim.config.SwissRailRaptorConfigGroup;
import ch.sbb.matsim.routing.pt.raptor.InitialStop;
import ch.sbb.matsim.routing.pt.raptor.RaptorIntermodalAccessEgress;
import ch.sbb.matsim.routing.pt.raptor.RaptorParameters;
import ch.sbb.matsim.routing.pt.raptor.RaptorStopFinder;
import ch.sbb.matsim.routing.pt.raptor.SwissRailRaptorData;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.facilities.Facility;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;
import org.matsim.utils.objectattributes.attributable.Attributes;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Paradas candidatas de acceso y de salida de un viaje en transporte publico, elegidas por el tiempo por P.
 *
 * Sustituye al buscador de SwissRailRaptor, que elige las paradas por la distancia en linea recta. Regla:
 *  1. candidatas = paradas a `umbral` segundos o menos por P (con el conector y las esperas medias de los cruces);
 *  2. si hay menos de 2, la mas rapida mas `ampliacion` segundos: primero dentro del arbol guardado de RutaPeatonalP
 *     y, si no hay ninguna, entre las anclas mas cercanas en linea recta, con busqueda sin limite de tiempo;
 *     ningun camino a una parada puede medir mas que el tope de acceso por P, y no se buscan anclas a mas de
 *     ese tope en linea recta (ni a mas de maxRadius);
 *  3. cada candidata lleva su tramo a pie por P, con el coste que le da el acceso intermodal del Raptor.
 * En el acceso el camino va del punto a la parada; en la salida, de la parada al punto.
 *
 * Segunda consulta ({@link #soloAutobus(boolean)}): cuando una parada esta cerca del origen y del destino, el Raptor puede
 * dar como mejor «ruta» ir andando a esa parada y seguir andando, sin subir a ningun autobus; tambien puede andar de una
 * parada a otra antes de subir. Para obligarle a buscar un autobus, RaptorPorP repite la consulta con las mismas
 * candidatas repartidas en dos conjuntos sin paradas comunes (cada parada comun se queda en el lado del que esta mas
 * cerca por P) y sin los tramos por P, con lo que el Raptor no anda entre paradas antes de la primera subida. Asi toda
 * ruta que devuelva lleva al menos un autobus.
 *
 * No replica los filtros por persona o por parada ni la eleccion aleatoria del modo de acceso de SwissRailRaptor:
 * si la configuracion los usa, falla al construirse.
 */
public final class BuscadorParadasP implements RaptorStopFinder {

	public static final AtomicLong BUSQUEDAS = new AtomicLong();
	public static final AtomicLong PARADAS = new AtomicLong();
	public static final AtomicLong AMPLIADAS = new AtomicLong();
	public static final AtomicLong AMPLIADAS_FUERA_DEL_ARBOL = new AtomicLong();
	public static final AtomicLong SIN_PARADAS = new AtomicLong();
	/** caminos a una parada descartados por medir mas que el tope por P */
	public static final AtomicLong DESCARTADAS_POR_EL_TOPE = new AtomicLong();
	/** paradas halladas en la ultima busqueda de acceso [0] y de salida [1] de este hilo; -1 si no ha habido busqueda */
	private static final ThreadLocal<int[]> ULTIMAS = ThreadLocal.withInitial(() -> new int[] {-1, -1});

	static void reiniciaUltimas() {
		int[] u = ULTIMAS.get();
		u[0] = -1;
		u[1] = -1;
	}

	static int[] ultimas() {
		return ULTIMAS.get().clone();
	}

	/** candidata de la ultima busqueda normal de este hilo, con el coste y el tiempo de su tramo por P */
	private record Hallada(TransitStopFacility parada, double coste, double tiempo, double distancia) {
	}

	@SuppressWarnings("unchecked")
	private static final ThreadLocal<List<Hallada>[]> HALLADAS = ThreadLocal.withInitial(() -> new List[] {new ArrayList<Hallada>(), new ArrayList<Hallada>()});
	private static final ThreadLocal<boolean[]> SOLO_AUTOBUS = ThreadLocal.withInitial(() -> new boolean[1]);
	/** segundas consultas atendidas (una por sentido) */
	public static final AtomicLong BUSQUEDAS_SOLO_AUTOBUS = new AtomicLong();

	/** con true, las busquedas siguientes de este hilo reparten las candidatas de la ultima busqueda normal (ver la clase) */
	static void soloAutobus(boolean v) {
		SOLO_AUTOBUS.get()[0] = v;
	}

	/** candidatas de la ultima busqueda normal, sin las paradas comunes que estan mas cerca del otro extremo del viaje */
	private List<InitialStop> repartidas(boolean acceso) {
		BUSQUEDAS_SOLO_AUTOBUS.incrementAndGet();
		List<Hallada>[] h = HALLADAS.get();
		java.util.Map<TransitStopFacility, Double> otro = new java.util.HashMap<>();
		for (Hallada x : h[acceso ? 1 : 0]) {
			otro.merge(x.parada(), x.tiempo(), Math::min);
		}
		List<InitialStop> o = new ArrayList<>();
		for (Hallada x : h[acceso ? 0 : 1]) {
			Double t = otro.get(x.parada());
			// parada comun: es de acceso si se llega a ella desde el origen en el mismo tiempo o menos que de ella al destino
			if (t == null || (acceso ? x.tiempo() <= t : x.tiempo() < t)) {
				o.add(new InitialStop(x.parada(), x.coste(), x.tiempo(), x.distancia(), GrafoP.MODO));
			}
		}
		return o;
	}
	/** anclas que se prueban, por cercania en linea recta, cuando no hay ninguna dentro del arbol guardado */
	private static final int ANCLAS_LEJANAS = 8;

	private final ModuloP m;
	private final RaptorIntermodalAccessEgress intermodal;
	private final double umbral;
	private final double ampliacion;
	private final double radioMaximo;
	private final double tope;
	private final ThreadLocal<RutaPeatonalP> andar;

	public BuscadorParadasP(ModuloP m, RaptorIntermodalAccessEgress intermodal, Config config) {
		this.m = m;
		this.intermodal = intermodal;
		this.umbral = m.opciones().umbralAccesoS();
		this.ampliacion = m.opciones().ampliacionAccesoS();
		this.andar = ThreadLocal.withInitial(m::nuevaRuta);
		SwissRailRaptorConfigGroup srr = ConfigUtils.addOrGetModule(config, SwissRailRaptorConfigGroup.class);
		double max = 100_000.0;
		if (srr.getIntermodalAccessEgressModeSelection() != SwissRailRaptorConfigGroup.IntermodalAccessEgressModeSelection.CalcLeastCostModePerStop) {
			throw new IllegalStateException("BuscadorParadasP no replica la eleccion aleatoria del modo de acceso de SwissRailRaptor");
		}
		for (SwissRailRaptorConfigGroup.IntermodalAccessEgressParameterSet ps : srr.getIntermodalAccessEgressParameterSets()) {
			if (!GrafoP.MODO.equals(ps.getMode()) || ps.getPersonFilterAttribute() != null || ps.getStopFilterAttribute() != null) {
				throw new IllegalStateException("BuscadorParadasP solo admite un acceso intermodal de modo walk, sin filtros por persona ni por parada");
			}
			max = ps.getMaxRadius();
		}
		this.tope = m.opciones().topeAccesoM();
		// una parada a mas del tope en linea recta tampoco cabe por P
		this.radioMaximo = Math.min(max, tope);
	}

	private record Candidata(int ancla, RutaPeatonalP.Camino camino) {
	}

	@Override
	public List<InitialStop> findStops(Facility de, Facility a, Person persona, double salida, Attributes atributos, RaptorParameters parametros, SwissRailRaptorData datos,
			Direction sentido) {
		boolean acceso = sentido == Direction.ACCESS;
		if (SOLO_AUTOBUS.get()[0]) {
			return repartidas(acceso);
		}
		BUSQUEDAS.incrementAndGet();
		List<Hallada> halladas = HALLADAS.get()[acceso ? 0 : 1];
		halladas.clear();
		Facility f = acceso ? de : a;
		List<InitialStop> o = new ArrayList<>();
		ConectoresP.Punto p = m.conectores().resolver(f);
		if (p == null || f.getCoord() == null) {
			SIN_PARADAS.incrementAndGet();
			ULTIMAS.get()[acceso ? 0 : 1] = 0;
			return o;
		}
		RutaPeatonalP ruta = andar.get();
		double x = f.getCoord().getX();
		double y = f.getCoord().getY();
		List<Candidata> cand = dentroDe(ruta, p, acceso, m.anclasCerca(x, y, umbral * ModuloP.V_COTA), umbral, true);
		if (paradas(cand) < 2) {
			// ampliacion: la mas rapida mas `ampliacion`, por P
			AMPLIADAS.incrementAndGet();
			List<Candidata> todas = dentroDe(ruta, p, acceso, m.anclasCerca(x, y, RutaPeatonalP.LIMITE_S * ModuloP.V_COTA), Double.MAX_VALUE, true);
			if (todas.isEmpty()) {
				AMPLIADAS_FUERA_DEL_ARBOL.incrementAndGet();
				double r = RutaPeatonalP.LIMITE_S * ModuloP.V_COTA;
				Collection<Integer> lejos = List.of();
				while (lejos.size() < ANCLAS_LEJANAS && r < radioMaximo && lejos.size() < m.anclas()) {
					r = Math.min(radioMaximo, r * 2.0);
					lejos = m.anclasCerca(x, y, r);
				}
				List<Integer> orden = new ArrayList<>(lejos);
				orden.sort((i, j) -> Double.compare(recta(i, x, y), recta(j, x, y)));
				todas = dentroDe(ruta, p, acceso, orden.subList(0, Math.min(ANCLAS_LEJANAS, orden.size())), Double.MAX_VALUE, false);
			}
			double t0 = Double.MAX_VALUE;
			for (Candidata c : todas) {
				t0 = Math.min(t0, c.camino().tiempo());
			}
			cand = new ArrayList<>();
			for (Candidata c : todas) {
				if (c.camino().tiempo() <= Math.max(umbral, t0 + ampliacion)) {
					cand.add(c);
				}
			}
		}
		for (Candidata c : cand) {
			for (TransitStopFacility s : m.paradasDe(c.ancla())) {
				Leg tramo = acceso ? ruta.tramo(f, s, salida, c.camino()) : ruta.tramo(s, f, salida, c.camino());
				RaptorIntermodalAccessEgress.RIntermodalAccessEgress ae = intermodal.calcIntermodalAccessEgress(List.of(tramo), parametros, persona, sentido);
				o.add(new InitialStop(s, ae.disutility, ae.travelTime, ae.routeParts));
				halladas.add(new Hallada(s, ae.disutility, ae.travelTime, tramo.getRoute().getDistance()));
			}
		}
		if (o.isEmpty()) {
			SIN_PARADAS.incrementAndGet();
		}
		PARADAS.addAndGet(o.size());
		ULTIMAS.get()[acceso ? 0 : 1] = o.size();
		return o;
	}

	private double recta(int ancla, double x, double y) {
		TransitStopFacility s = m.paradasDe(ancla).get(0);
		return Math.hypot(s.getCoord().getX() - x, s.getCoord().getY() - y);
	}

	private int paradas(List<Candidata> cand) {
		int n = 0;
		for (Candidata c : cand) {
			n += m.paradasDe(c.ancla()).size();
		}
		return n;
	}

	/** anclas con camino por P desde el punto (acceso) o hasta el punto (salida) en `limite` segundos o menos */
	private List<Candidata> dentroDe(RutaPeatonalP ruta, ConectoresP.Punto p, boolean acceso, Collection<Integer> anclas, double limite, boolean soloArbol) {
		List<Candidata> o = new ArrayList<>();
		for (Integer ancla : anclas) {
			ConectoresP.Punto q = m.puntoDeAncla(ancla);
			RutaPeatonalP.Camino c = acceso ? ruta.camino(p, q, soloArbol) : ruta.camino(q, p, soloArbol);
			if (c != null && c.tiempo() <= limite) {
				if (c.distancia() > tope) {
					DESCARTADAS_POR_EL_TOPE.incrementAndGet();
					continue;
				}
				o.add(new Candidata(ancla, c));
			}
		}
		return o;
	}
}
