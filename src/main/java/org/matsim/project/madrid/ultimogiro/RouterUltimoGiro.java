package org.matsim.project.madrid.ultimogiro;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.api.core.v01.population.Person;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.network.turnRestrictions.DisallowedNextLinks;
import org.matsim.core.router.speedy.SpeedyALTFactory;
import org.matsim.core.router.util.LeastCostPathCalculator;
import org.matsim.core.router.util.LeastCostPathCalculatorFactory;
import org.matsim.core.router.util.TravelDisutility;
import org.matsim.core.router.util.TravelTime;
import org.matsim.vehicles.Vehicle;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Problema 6 (giros sobre V v3), prototipo de la opcion C para el limite S-05/S-25 de MATSim 2026.0: SpeedyALT
 * no evalua la entrada al enlace de destino, asi que una ruta puede acabar con un giro prohibido.
 *
 * Envuelve a SpeedyALT sin modificarlo. Tras cada ruta comprueba la secuencia completa (enlace de salida, ruta,
 * enlace de destino) contra DisallowedNextLinks de la subred modal. Si es ilegal, prueba a entrar al destino por
 * cada uno de los otros enlaces que llegan a su nodo de origen: calcula la ruta hasta ese enlace, comprueba la
 * secuencia completa y se queda con la legal de menor coste. Si la ruta hasta ese enlace vuelve a ser ilegal en
 * su entrada, repite la busqueda un nivel mas atras (hasta PROFUNDIDAD niveles). Si ninguna es legal, devuelve
 * null (sin ruta).
 *
 * No es parte del repositorio MATSim: vive en resultados/2026-11-19_giros_V_v3/java. Limite conocido: la ruta
 * corregida es la mejor entre las que entran por cada predecesor con la ruta optima hasta el; no es un optimo
 * global demostrado.
 */
public final class RouterUltimoGiro implements LeastCostPathCalculatorFactory {

	public static final AtomicLong CONSULTAS = new AtomicLong();
	public static final AtomicLong ILEGALES = new AtomicLong();
	public static final AtomicLong CORREGIDAS = new AtomicLong();
	public static final AtomicLong SIN_RUTA_LEGAL = new AtomicLong();

	/** niveles de enlaces anteriores al destino que se prueban como entrada */
	public static final int PROFUNDIDAD = 3;

	private final LeastCostPathCalculatorFactory base = new SpeedyALTFactory();

	@Override
	public LeastCostPathCalculator createPathCalculator(Network network, TravelDisutility coste, TravelTime tiempo) {
		return new Calc(base.createPathCalculator(network, coste, tiempo), coste, tiempo);
	}

	/** true si la secuencia de enlaces no contiene ninguna secuencia prohibida de la (sub)red. */
	public static boolean legal(List<Link> s) {
		for (int i = 0; i < s.size() - 1; i++) {
			DisallowedNextLinks d = NetworkUtils.getDisallowedNextLinks(s.get(i));
			if (d == null) {
				continue;
			}
			for (List<Id<Link>> q : d.getMergedDisallowedLinkSequences()) {
				if (i + q.size() >= s.size()) {
					continue;
				}
				boolean igual = true;
				for (int k = 0; k < q.size(); k++) {
					if (!s.get(i + 1 + k).getId().equals(q.get(k))) {
						igual = false;
						break;
					}
				}
				if (igual) {
					return false;
				}
			}
		}
		return true;
	}

	public static List<Link> completa(Link a, LeastCostPathCalculator.Path p, Link b) {
		List<Link> s = new ArrayList<>(p.links.size() + 2);
		s.add(a);
		s.addAll(p.links);
		if (a != b || !p.links.isEmpty()) {
			s.add(b);
		}
		return s;
	}

	private static final class Calc implements LeastCostPathCalculator {
		private final LeastCostPathCalculator d;
		private final TravelDisutility coste;
		private final TravelTime tiempo;

		Calc(LeastCostPathCalculator d, TravelDisutility coste, TravelTime tiempo) {
			this.d = d;
			this.coste = coste;
			this.tiempo = tiempo;
		}

		@Override
		public Path calcLeastCostPath(Node from, Node to, double t, Person person, Vehicle vehicle) {
			return d.calcLeastCostPath(from, to, t, person, vehicle);
		}

		@Override
		public Path calcLeastCostPath(Link a, Link b, double t, Person person, Vehicle vehicle) {
			CONSULTAS.incrementAndGet();
			Path p = d.calcLeastCostPath(a, b, t, person, vehicle);
			if (p == null || a == b || legal(completa(a, p, b))) {
				return p;
			}
			ILEGALES.incrementAndGet();
			Path mejor = buscar(a, b, new ArrayList<>(), t, person, vehicle, PROFUNDIDAD);
			if (mejor == null) {
				SIN_RUTA_LEGAL.incrementAndGet();
			} else {
				CORREGIDAS.incrementAndGet();
			}
			return mejor;
		}

		/**
		 * Mejor ruta legal de a hasta b que termina con los enlaces de «sufijo» (obligados, sin incluir b). Prueba cada
		 * enlace que llega al primer enlace obligado; si la ruta hasta el vuelve a ser ilegal en su entrada, baja un nivel.
		 */
		private Path buscar(Link a, Link b, List<Link> sufijo, double t, Person person, Vehicle vehicle, int prof) {
			Link primero = sufijo.isEmpty() ? b : sufijo.get(0);
			Path mejor = null;
			for (Link pre : primero.getFromNode().getInLinks().values()) {
				if (pre == b || sufijo.contains(pre)) {
					continue;
				}
				List<Link> cola = new ArrayList<>(sufijo.size() + 2);
				cola.add(pre);
				cola.addAll(sufijo);
				cola.add(b);
				if (!legal(cola)) {
					continue;
				}
				Path cand = null;
				if (pre == a) {
					cand = construir(null, null, sufijo, a, t, person, vehicle);
				} else {
					Path q = d.calcLeastCostPath(a, pre, t, person, vehicle);
					if (q == null) {
						continue;
					}
					List<Link> s = new ArrayList<>(q.links.size() + cola.size() + 1);
					s.add(a);
					s.addAll(q.links);
					s.addAll(cola);
					if (legal(s)) {
						cand = construir(q, pre, sufijo, a, t, person, vehicle);
					} else if (prof > 1) {
						List<Link> suf2 = new ArrayList<>(sufijo.size() + 1);
						suf2.add(pre);
						suf2.addAll(sufijo);
						cand = buscar(a, b, suf2, t, person, vehicle, prof - 1);
					}
				}
				if (cand != null && (mejor == null || cand.travelCost < mejor.travelCost)) {
					mejor = cand;
				}
			}
			return mejor;
		}

		private Path construir(Path q, Link pre, List<Link> sufijo, Link a, double t, Person person, Vehicle vehicle) {
			List<Link> links = new ArrayList<>();
			List<Node> nodes = new ArrayList<>();
			double tt = 0;
			double c = 0;
			if (q != null) {
				links.addAll(q.links);
				nodes.addAll(q.nodes);
				tt = q.travelTime;
				c = q.travelCost;
				links.add(pre);
				nodes.add(pre.getToNode());
				c += coste.getLinkTravelDisutility(pre, t + tt, person, vehicle);
				tt += tiempo.getLinkTravelTime(pre, t + tt, person, vehicle);
			} else {
				nodes.add(a.getToNode());
			}
			for (Link l : sufijo) {
				links.add(l);
				nodes.add(l.getToNode());
				c += coste.getLinkTravelDisutility(l, t + tt, person, vehicle);
				tt += tiempo.getLinkTravelTime(l, t + tt, person, vehicle);
			}
			return new Path(nodes, links, tt, c);
		}
	}
}
