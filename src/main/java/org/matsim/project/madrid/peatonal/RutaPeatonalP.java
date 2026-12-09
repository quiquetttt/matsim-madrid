package org.matsim.project.madrid.peatonal;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.PlanElement;
import org.matsim.api.core.v01.population.Route;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.population.routes.RouteUtils;
import org.matsim.core.router.LinkWrapperFacilityI;
import org.matsim.core.router.RoutingModule;
import org.matsim.core.router.RoutingRequest;
import org.matsim.core.utils.geometry.CoordUtils;
import org.matsim.facilities.Facility;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Modulo de ruta del modo walk sobre el grafo P: ruta por la red P, sin congestion entre peatones y sin caminar por
 * los enlaces de V.
 *
 * Devuelve un unico tramo walk. QSim no lo simula en la cola (walk no es mainMode): lo teletransporta durante el
 * tiempo calculado aqui. La ruta es generica, entre los enlaces de origen y destino tal como los da el plan (enlaces
 * de V o de parada), para que el resto de MATSim encuentre a la persona donde espera; la secuencia de enlaces de P
 * recorrida va en la descripcion de la ruta, y su distancia y su tiempo en la ruta.
 *
 * El camino es exacto entre los dos puntos proyectados: se parte de los dos extremos del enlace de salida y se llega
 * por los dos del de llegada. El tiempo incluye el conector (distancia del punto a su enlace de P) a la velocidad de
 * marcha en llano y la espera media de los cruces (dentro del tiempo de cada enlace).
 *
 * Reglas de P v2:
 *  - «solo destino»: los enlaces restringidos solo se usan al principio o al final del tramo, nunca de paso
 *    (ver {@link GrafoP});
 *  - no hay tramos en linea recta: si no hay camino por P, el tramo no se hace. Como modulo de ruta de MATSim devuelve
 *    un tramo marcado como inviable y lo anota en {@link SinCaminoP}, que retira a la persona antes de simular;
 *  - un viaje entero a pie no puede medir mas del tope por el camino de P (ni, por tanto, en linea recta).
 */
public final class RutaPeatonalP implements RoutingModule {

	/** limite del arbol guardado: cubre el acceso a las paradas candidatas y su ampliacion */
	static final double LIMITE_S = 1800.0;

	public static final AtomicLong CONSULTAS = new AtomicLong();
	public static final AtomicLong SIN_CAMINO = new AtomicLong();
	public static final AtomicLong ARBOLES = new AtomicLong();
	public static final AtomicLong MISMO_ENLACE = new AtomicLong();
	public static final AtomicLong CON_ENLACE_RESTRINGIDO = new AtomicLong();

	private final GrafoP g;
	private final ConectoresP con;
	private final double vLlano;
	private final double topeAPieM;
	private long claveLlegadaAnterior = Long.MIN_VALUE;

	public RutaPeatonalP(GrafoP g, ConectoresP con, double vLlano, double topeAPieM) {
		this.g = g;
		this.con = con;
		this.vLlano = vLlano;
		this.topeAPieM = topeAPieM;
	}

	public double velocidadLlano() {
		return vLlano;
	}

	public double topeAPieM() {
		return topeAPieM;
	}

	/** resultado de una consulta: tiempo y distancia con los conectores; esperas = espera media de los cruces del camino */
	public record Camino(double tiempo, double distancia, List<Link> enlaces, ConectoresP.Punto a, ConectoresP.Punto b, double esperas, int restringidos) {
	}

	/** distancia en linea recta entre dos extremos de viaje, o 0 si falta alguna coordenada */
	public static double recta(Facility de, Facility a) {
		return (de.getCoord() == null || a.getCoord() == null) ? 0.0 : CoordUtils.calcEuclideanDistance(de.getCoord(), a.getCoord());
	}

	/** extremo de actividad: ni una parada ni un vehiculo aparcado */
	private static boolean esActividad(Facility f) {
		return !(f instanceof TransitStopFacility) && !(f instanceof LinkWrapperFacilityI);
	}

	@Override
	public List<? extends PlanElement> calcRoute(RoutingRequest r) {
		Facility de = r.getFromFacility();
		Facility a = r.getToFacility();
		List<PlanElement> o = new ArrayList<>(1);
		if (esActividad(de) && esActividad(a) && recta(de, a) > topeAPieM) {
			o.add(SinCaminoP.tramo(r.getPerson(), de, a, r.getDepartureTime(), SinCaminoP.SUPERA_TOPE));
			return o;
		}
		Camino c = camino(de, a);
		if (c != null && esActividad(de) && esActividad(a) && c.distancia() > topeAPieM) {
			o.add(SinCaminoP.tramo(r.getPerson(), de, a, r.getDepartureTime(), SinCaminoP.SUPERA_TOPE));
			return o;
		}
		if (c == null && (de instanceof TransitStopFacility || a instanceof TransitStopFacility)) {
			// lo pide el buscador de paradas de SwissRailRaptor: sin camino por P, esa parada se descarta
			return null;
		}
		o.add(c == null ? SinCaminoP.tramo(r.getPerson(), de, a, r.getDepartureTime(), SinCaminoP.SIN_CAMINO) : tramo(de, a, r.getDepartureTime(), c));
		return o;
	}

	/** tramo walk por P entre dos extremos, o null si no hay camino por P (nunca una linea recta) */
	public Leg tramoPorP(Facility de, Facility a, double salida) {
		Camino c = camino(de, a);
		return c == null ? null : tramo(de, a, salida, c);
	}

	Leg tramo(Facility de, Facility a, double salida, Camino c) {
		Leg leg = PopulationUtils.createLeg(TransportMode.walk);
		Id<Link> primero = c.enlaces.isEmpty() ? null : c.enlaces.get(0).getId();
		Id<Link> ultimo = c.enlaces.isEmpty() ? null : c.enlaces.get(c.enlaces.size() - 1).getId();
		Route route = RouteUtils.createGenericRouteImpl(enlaceDe(de, primero), enlaceDe(a, ultimo));
		double t = Math.ceil(c.tiempo);
		route.setTravelTime(t);
		route.setDistance(c.distancia);
		StringBuilder sb = new StringBuilder();
		for (Link l : c.enlaces) {
			if (sb.length() > 0) {
				sb.append(' ');
			}
			sb.append(l.getId());
		}
		route.setRouteDescription(sb.toString());
		leg.setRoute(route);
		leg.setDepartureTime(salida);
		leg.setTravelTime(t);
		if (c.esperas > 0) {
			leg.getAttributes().putAttribute("esperas_cruces_s", Math.round(c.esperas * 10.0) / 10.0);
		}
		return leg;
	}

	private static Id<Link> enlaceDe(Facility f, Id<Link> siNo) {
		try {
			Id<Link> id = f.getLinkId();
			return id != null ? id : siNo;
		} catch (RuntimeException e) {
			return siNo;
		}
	}

	/** camino mas rapido por P entre dos extremos de viaje, o null si no lo hay */
	public Camino camino(Facility de, Facility a) {
		ConectoresP.Punto pa = con.resolver(de);
		ConectoresP.Punto pb = con.resolver(a);
		if (pa == null || pb == null) {
			CONSULTAS.incrementAndGet();
			SIN_CAMINO.incrementAndGet();
			return null;
		}
		return camino(pa, pb);
	}

	Camino camino(ConectoresP.Punto pa, ConectoresP.Punto pb) {
		return camino(pa, pb, false);
	}

	/**
	 * Con soloArbol = true no se busca mas alla del arbol guardado (LIMITE_S): devuelve null si el destino queda fuera.
	 * Sirve para probar muchas paradas candidatas desde el mismo punto sin lanzar una busqueda larga por cada una.
	 */
	Camino camino(ConectoresP.Punto pa, ConectoresP.Punto pb, boolean soloArbol) {
		CONSULTAS.incrementAndGet();
		int ea = pa.enlace();
		int eb = pb.enlace();
		int oa = g.opuesto[ea];
		int ob = g.opuesto[eb];
		double tCon = (pa.conector() + pb.conector()) / vLlano;
		double dCon = pa.conector() + pb.conector();
		// mismo tramo (mismo enlace o su opuesto): se anda a lo largo de el
		double mejorT = Double.MAX_VALUE;
		List<Link> mejor = null;
		double mejorD = 0;
		double mejorE = 0;
		if (ea == eb || oa == eb) {
			double fb = ea == eb ? pb.frac() : 1.0 - pb.frac();
			double df = fb - pa.frac();
			int usado = df >= 0 ? ea : oa;
			if (usado >= 0) {
				mejorT = Math.abs(df) * g.tiempo[usado];
				mejorD = Math.abs(df) * g.largo[usado];
				mejorE = Math.abs(df) * g.demora[usado];
				mejor = new ArrayList<>(List.of(g.enlace[usado]));
				MISMO_ENLACE.incrementAndGet();
			}
		}
		// salidas: hasta el nodo final del enlace (por el propio enlace) y hasta el inicial (por el opuesto)
		int a1 = g.hasta[ea];
		double ta1 = (1.0 - pa.frac()) * g.tiempo[ea];
		int a0 = oa >= 0 ? g.desde[ea] : -1;
		double ta0 = oa >= 0 ? pa.frac() * g.tiempo[oa] : 0;
		// llegadas: desde el nodo inicial (por el propio enlace) y desde el final (por el opuesto)
		int b0 = g.desde[eb];
		double tb0 = pb.frac() * g.tiempo[eb];
		int b1 = ob >= 0 ? g.hasta[eb] : -1;
		double tb1 = ob >= 0 ? (1.0 - pb.frac()) * g.tiempo[ob] : 0;
		// «solo destino»: capa tras el primer enlace y capas validas antes del ultimo (el opuesto es del mismo tramo)
		int capaA = g.capaTras(ea);
		int capasB = g.capasAntesDe(eb);
		int capaB = g.capaTras(eb);
		int capasA = g.capasAntesDe(ea);

		if (g.comp[a1] != g.comp[b0]) {
			// trozos de P sin union: no hay camino (no se inventa ninguno)
			if (mejor == null) {
				SIN_CAMINO.incrementAndGet();
				return null;
			}
			return new Camino(mejorT + tCon, mejorD + dCon, mejor, pa, pb, mejorE, g.restr[ea] ? 1 : 0);
		}
		long kA = clave(ea, pa.frac());
		long kB = clave(eb, pb.frac());
		GrafoP.Trabajo wf = g.trabajo(false);
		GrafoP.Trabajo wb = g.trabajo(true);
		boolean usarInverso = wb.clave == kB || (wf.clave != kA && claveLlegadaAnterior == kB);
		claveLlegadaAnterior = kB;
		double tRed = Double.MAX_VALUE;
		int estadoFin = -1;
		boolean porInverso = false;
		if (usarInverso) {
			if (wb.clave != kB) {
				wb.iniciar();
				wb.fuente(b0, capaB, tb0);
				if (b1 >= 0) {
					wb.fuente(b1, capaB, tb1);
				}
				wb.correr(LIMITE_S, -1, 0, -1, 0);
				wb.clave = kB;
				ARBOLES.incrementAndGet();
			}
			int s1 = wb.mejor(a1, capasA);
			if (s1 >= 0 && ta1 + wb.dist[s1] < tRed) {
				tRed = ta1 + wb.dist[s1];
				estadoFin = s1;
				porInverso = true;
			}
			int s0 = a0 >= 0 ? wb.mejor(a0, capasA) : -1;
			if (s0 >= 0 && ta0 + wb.dist[s0] < tRed) {
				tRed = ta0 + wb.dist[s0];
				estadoFin = s0;
				porInverso = true;
			}
		}
		if (estadoFin < 0) {
			if (wf.clave != kA && !usarInverso) {
				wf.iniciar();
				wf.fuente(a1, capaA, ta1);
				if (a0 >= 0) {
					wf.fuente(a0, capaA, ta0);
				}
				wf.correr(LIMITE_S, -1, 0, -1, 0);
				wf.clave = kA;
				ARBOLES.incrementAndGet();
			}
			// si el arbol inverso (completo hasta el limite) no alcanza el origen, el camino supera el limite:
			// se pasa directamente a la busqueda sin limite
			boolean arbolDeA = wf.clave == kA;
			if (!arbolDeA || !(wf.mejor(b0, capasB) >= 0 || (b1 >= 0 && wf.mejor(b1, capasB) >= 0))) {
				if (soloArbol) {
					return mejor == null ? null : new Camino(mejorT + tCon, mejorD + dCon, mejor, pa, pb, mejorE, g.restr[ea] ? 1 : 0);
				}
				// fuera del arbol limitado: busqueda sin limite hasta las dos llegadas
				wf.iniciar();
				wf.fuente(a1, capaA, ta1);
				if (a0 >= 0) {
					wf.fuente(a0, capaA, ta0);
				}
				wf.correr(Double.MAX_VALUE, b0, capasB, b1, capasB);
				ARBOLES.incrementAndGet();
			}
			int s0 = wf.mejor(b0, capasB);
			if (s0 >= 0 && wf.dist[s0] + tb0 < tRed) {
				tRed = wf.dist[s0] + tb0;
				estadoFin = s0;
			}
			int s1 = b1 >= 0 ? wf.mejor(b1, capasB) : -1;
			if (s1 >= 0 && wf.dist[s1] + tb1 < tRed) {
				tRed = wf.dist[s1] + tb1;
				estadoFin = s1;
			}
		}
		if (estadoFin >= 0 && tRed < mejorT) {
			List<Link> medio;
			int nodoIni;
			int nodoLlegada;
			if (porInverso) {
				medio = wb.camino(estadoFin);
				nodoIni = estadoFin / 3;
				nodoLlegada = wb.raiz(estadoFin);
			} else {
				medio = wf.camino(estadoFin);
				nodoIni = wf.raiz(estadoFin);
				nodoLlegada = estadoFin / 3;
			}
			List<Link> todo = new ArrayList<>(medio.size() + 2);
			double d = 0;
			double esp = 0;
			int primero = nodoIni == a1 ? ea : oa;
			double fPrimero = nodoIni == a1 ? (1.0 - pa.frac()) : pa.frac();
			todo.add(g.enlace[primero]);
			d += fPrimero * g.largo[primero];
			esp += fPrimero * g.demora[primero];
			for (Link l : medio) {
				todo.add(l);
				d += l.getLength();
				esp += g.demora[g.indice(l.getId())];
			}
			int ultimo = nodoLlegada == b0 ? eb : ob;
			double fUltimo = nodoLlegada == b0 ? pb.frac() : (1.0 - pb.frac());
			todo.add(g.enlace[ultimo]);
			d += fUltimo * g.largo[ultimo];
			esp += fUltimo * g.demora[ultimo];
			mejorT = tRed;
			mejorD = d;
			mejorE = esp;
			mejor = todo;
		}
		if (mejor == null) {
			SIN_CAMINO.incrementAndGet();
			return null;
		}
		int nr = 0;
		for (Link l : mejor) {
			if (g.restr[g.indice(l.getId())]) {
				nr++;
			}
		}
		if (nr > 0) {
			CON_ENLACE_RESTRINGIDO.incrementAndGet();
		}
		return new Camino(mejorT + tCon, mejorD + dCon, mejor, pa, pb, mejorE, nr);
	}

	private static long clave(int enlace, double frac) {
		return ((long) enlace << 21) | Math.round(frac * 1_000_000.0);
	}
}
