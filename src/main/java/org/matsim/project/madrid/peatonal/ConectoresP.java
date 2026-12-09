package org.matsim.project.madrid.peatonal;

import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Identifiable;
import org.matsim.api.core.v01.network.Link;
import org.matsim.core.router.LinkWrapperFacilityI;
import org.matsim.facilities.Facility;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Interfaz de P con V y con las paradas: de donde sale y adonde llega un tramo a pie.
 *
 * P no comparte nodos con V. Un extremo de viaje se lleva a P por este orden:
 *  1. parada de transporte publico: el enlace de P que termina en su ancla (tabla paradas_a_p.tsv, hecha en el SIG
 *     sin cruzar barreras ni la calzada);
 *  2. el propio enlace, si ya es de P;
 *  3. enlace de V (actividad o coche aparcado): su enlace de P por regla (tabla v_a_p.tsv: mismo eje, o acera del lado
 *     derecho), siempre de la red principal de P. Si el enlace de V no tiene enlace de P por regla (via rapida, sin
 *     via andable a lo largo), la tabla trae una fila de reserva (quinta columna = reserva): el enlace mas cercano de la
 *     red principal. Se cuenta aparte;
 *  4. ultimo recurso, contado aparte: el enlace de la red principal de P mas cercano a la coordenada.
 */
public final class ConectoresP {

	/** punto sobre un enlace de P: indice del enlace, fraccion desde su nodo de origen y distancia del conector en m */
	public record Punto(int enlace, double frac, double conector, String via) {
	}

	private final GrafoP g;
	private final Map<Id<Link>, Integer> vAP = new HashMap<>();
	private final Map<String, Integer> paradaAP = new HashMap<>();
	private final java.util.Set<Id<Link>> vReserva = new java.util.HashSet<>();
	public final AtomicLong porReserva = new AtomicLong();
	public int filasVAPReserva;
	public final AtomicLong porParada = new AtomicLong();
	public final AtomicLong porEnlaceP = new AtomicLong();
	public final AtomicLong porTabla = new AtomicLong();
	public final AtomicLong porCercania = new AtomicLong();
	public final AtomicLong sinResolver = new AtomicLong();
	public int filasVAP;
	public int filasVAPSinEnlace;
	public int filasParadas;
	public int filasParadasSinEnlace;

	public ConectoresP(GrafoP g) {
		this.g = g;
	}

	public static ConectoresP cargar(GrafoP g, Path vAP, Path paradas) throws IOException {
		ConectoresP c = new ConectoresP(g);
		if (vAP != null) {
			try (BufferedReader r = Files.newBufferedReader(vAP, StandardCharsets.UTF_8)) {
				r.readLine();
				for (String l; (l = r.readLine()) != null; ) {
					if (l.isBlank()) {
						continue;
					}
					String[] p = l.split("\t", -1);
					int e = g.indice(Id.createLinkId(p[1]));
					c.filasVAP++;
					if (e < 0) {
						c.filasVAPSinEnlace++;
					} else {
						c.vAP.put(Id.createLinkId(p[0]), e);
						if (p.length > 4 && "reserva".equals(p[4])) {
							c.vReserva.add(Id.createLinkId(p[0]));
							c.filasVAPReserva++;
						}
					}
				}
			}
		}
		if (paradas != null) {
			try (BufferedReader r = Files.newBufferedReader(paradas, StandardCharsets.UTF_8)) {
				r.readLine();
				for (String l; (l = r.readLine()) != null; ) {
					if (l.isBlank()) {
						continue;
					}
					String[] p = l.split("\t", -1);
					int e = g.indice(Id.createLinkId(p[1]));
					c.filasParadas++;
					if (e < 0) {
						c.filasParadasSinEnlace++;
					} else {
						c.paradaAP.put(p[0], e);
					}
				}
			}
		}
		return c;
	}

	public void ponerEnlaceV(Id<Link> v, Id<Link> p) {
		int e = g.indice(p);
		if (e < 0) {
			throw new IllegalArgumentException("no es un enlace de P: " + p);
		}
		vAP.put(v, e);
	}

	public void ponerParada(String parada, Id<Link> p) {
		int e = g.indice(p);
		if (e < 0) {
			throw new IllegalArgumentException("no es un enlace de P: " + p);
		}
		paradaAP.put(parada, e);
	}

	/** enlace de P de una parada, o -1 */
	public int enlaceDeParada(String parada) {
		Integer e = paradaAP.get(parada);
		return e == null ? -1 : e;
	}

	public Punto resolver(Facility f) {
		// un vehiculo aparcado (LinkWrapperFacilityI) esta junto al bordillo: su conector no suma distancia
		boolean aparcado = f instanceof LinkWrapperFacilityI;
		if (!aparcado && f instanceof Identifiable<?> i) {
			Object idp = null;
			try {
				idp = i.getId();
			} catch (RuntimeException ex) {
				// sin identificador
			}
			Integer e = idp == null ? null : paradaAP.get(idp.toString());
			if (e != null) {
				porParada.incrementAndGet();
				// el ancla de la parada es el nodo final del enlace: fraccion 1, sin conector
				return new Punto(e, 1.0, 0.0, "parada");
			}
		}
		Id<Link> id = null;
		try {
			id = f.getLinkId();
		} catch (RuntimeException ex) {
			// hay Facility que lanzan en lugar de devolver null
		}
		Coord c = f.getCoord();
		if (id != null) {
			int e = g.indice(id);
			String via = "enlace_P";
			if (e < 0) {
				Integer t = vAP.get(id);
				if (t != null) {
					e = t;
					via = vReserva.contains(id) ? "reserva_V_P" : "tabla_V_P";
				}
			}
			if (e >= 0) {
				(via.equals("enlace_P") ? porEnlaceP : via.equals("reserva_V_P") ? porReserva : porTabla).incrementAndGet();
				if (c == null) {
					return new Punto(e, 0.5, 0.0, via);
				}
				double[] q = g.distanciaACuerda(e, c);
				return new Punto(e, q[0], aparcado ? 0.0 : q[1], via);
			}
		}
		if (c == null) {
			sinResolver.incrementAndGet();
			return null;
		}
		int e = g.masCercano(c);
		if (e < 0) {
			sinResolver.incrementAndGet();
			return null;
		}
		porCercania.incrementAndGet();
		double[] q = g.distanciaACuerda(e, c);
		return new Punto(e, q[0], q[1], "mas_cercano");
	}

	public String contadores() {
		return "{\"por_parada\":" + porParada + ",\"por_enlace_P\":" + porEnlaceP + ",\"por_tabla_V_P\":" + porTabla + ",\"por_reserva_V_P\":" + porReserva + ",\"filas_v_a_p_de_reserva\":" + filasVAPReserva + ",\"por_enlace_mas_cercano\":" + porCercania
				+ ",\"sin_resolver\":" + sinResolver + ",\"filas_v_a_p\":" + filasVAP + ",\"filas_v_a_p_sin_enlace\":" + filasVAPSinEnlace
				+ ",\"filas_paradas\":" + filasParadas + ",\"filas_paradas_sin_enlace\":" + filasParadasSinEnlace + "}";
	}
}
