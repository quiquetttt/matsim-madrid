package org.matsim.project.madrid.permisos;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.population.Person;
import org.matsim.core.router.costcalculators.TravelDisutilityFactory;
import org.matsim.core.router.util.TravelDisutility;
import org.matsim.core.router.util.TravelTime;
import org.matsim.vehicles.Vehicle;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * Prototipo del problema 2+3 (permisos de V): acceso "solo destino" como penalizacion de coste en el router.
 *
 * Un enlace penalizado para un modo sigue abierto (el modo esta en allowedModes), pero recorrerlo suma una
 * penalizacion fija, en segundos, al coste generalizado. Asi el router solo lo usa si el origen o el destino estan
 * dentro o si no hay alternativa. No es una prohibicion: QSim no la conoce y el tiempo de viaje no cambia.
 *
 * Entrada TSV con cabecera: modo, link_id, penal_s. El mapa se guarda por modo y por Id de enlace, para que funcione
 * tambien sobre las subredes modales que crea TransportModeNetworkFilter. Ademas se escribe el atributo
 * penal_acceso_MODO en el enlace, como registro.
 */
public final class PenalizacionAcceso {

	public static final String ATRIBUTO = "penal_acceso_";
	private final Map<String, Map<Id<Link>, Double>> porModo = new HashMap<>();

	public static PenalizacionAcceso vacia() {
		return new PenalizacionAcceso();
	}

	public static PenalizacionAcceso cargar(Network red, Path tsv) throws IOException {
		PenalizacionAcceso p = new PenalizacionAcceso();
		try (BufferedReader r = Files.newBufferedReader(tsv, StandardCharsets.UTF_8)) {
			String[] cab = r.readLine().split("\t");
			int im = -1;
			int il = -1;
			int ip = -1;
			for (int i = 0; i < cab.length; i++) {
				if (cab[i].equals("modo")) {
					im = i;
				} else if (cab[i].equals("link_id")) {
					il = i;
				} else if (cab[i].equals("penal_s")) {
					ip = i;
				}
			}
			for (String l; (l = r.readLine()) != null; ) {
				if (l.isBlank()) {
					continue;
				}
				String[] c = l.split("\t", -1);
				p.poner(red, c[im], c[il], Double.parseDouble(c[ip]));
			}
		}
		return p;
	}

	public void poner(Network red, String modo, String enlace, double penal) {
		Id<Link> id = Id.createLinkId(enlace);
		Link k = red.getLinks().get(id);
		if (k == null) {
			throw new IllegalStateException("Penalizacion con enlace inexistente: " + enlace);
		}
		if (!k.getAllowedModes().contains(modo)) {
			throw new IllegalStateException("Penalizacion en enlace sin el modo " + modo + ": " + enlace);
		}
		if (!(penal > 0)) {
			throw new IllegalStateException("Penalizacion no positiva en " + enlace);
		}
		porModo.computeIfAbsent(modo, x -> new HashMap<>()).put(id, penal);
		k.getAttributes().putAttribute(ATRIBUTO + modo, penal);
	}

	public double penal(String modo, Id<Link> enlace) {
		Map<Id<Link>, Double> m = porModo.get(modo);
		if (m == null) {
			return 0.0;
		}
		Double v = m.get(enlace);
		return v == null ? 0.0 : v;
	}

	public int enlaces(String modo) {
		Map<Id<Link>, Double> m = porModo.get(modo);
		return m == null ? 0 : m.size();
	}

	/** Coste = tiempo de viaje + penalizacion del enlace para el modo. La cota minima incluye la penalizacion. */
	public TravelDisutility coste(String modo, TravelTime tt) {
		Map<Id<Link>, Double> m = porModo.getOrDefault(modo, Map.of());
		return new TravelDisutility() {
			private double extra(Link l) {
				Double v = m.get(l.getId());
				return v == null ? 0.0 : v;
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

	public TravelDisutilityFactory fabrica(String modo) {
		return tt -> coste(modo, tt);
	}
}
