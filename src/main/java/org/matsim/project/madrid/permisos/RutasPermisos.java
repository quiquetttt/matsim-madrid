package org.matsim.project.madrid.permisos;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.network.algorithms.TransportModeNetworkFilter;
import org.matsim.core.network.io.MatsimNetworkReader;
import org.matsim.core.router.speedy.SpeedyALTFactory;
import org.matsim.core.router.util.LeastCostPathCalculator;
import org.matsim.core.trafficmonitoring.FreeSpeedTravelTime;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Consulta directa al router de MATSim (SpeedyALT sobre la subred modal, con DisallowedNextLinks), con el coste del
 * prototipo de acceso finalista. Igual que verificacionv.RutasCatalogo, mas la penalizacion opcional.
 *
 * Entrada TSV: caso, modo, desde, hasta, hora_s. Salida TSV: caso, modo, estado, n_enlaces, longitud_m, tt_s, coste,
 * n_penalizados, enlaces. Estados: ruta, sin_ruta, origen_fuera_de_subred, destino_fuera_de_subred.
 *
 * Uso: RutasPermisos network.xml.gz consultas.tsv salida.tsv [penalizados.tsv]
 */
public final class RutasPermisos {

	private RutasPermisos() {
	}

	public static void main(String[] args) throws IOException {
		Path salida = Path.of(args[2]);
		if (Files.exists(salida)) {
			throw new IllegalStateException("La salida ya existe: " + salida);
		}
		Network red = NetworkUtils.createNetwork();
		new MatsimNetworkReader(red).readFile(args[0]);
		PenalizacionAcceso pen = args.length > 3 ? PenalizacionAcceso.cargar(red, Path.of(args[3])) : PenalizacionAcceso.vacia();
		Map<String, Network> sub = new HashMap<>();
		Map<String, LeastCostPathCalculator> routers = new HashMap<>();
		FreeSpeedTravelTime tt = new FreeSpeedTravelTime();
		long inicio = System.currentTimeMillis();
		long nRutas = 0;
		long nSin = 0;
		long nPen = 0;
		try (BufferedReader r = Files.newBufferedReader(Path.of(args[1]), StandardCharsets.UTF_8);
			 BufferedWriter w = Files.newBufferedWriter(salida, StandardCharsets.UTF_8)) {
			w.write("caso\tmodo\testado\tn_enlaces\tlongitud_m\ttt_s\tcoste\tn_penalizados\tenlaces\n");
			String[] cab = r.readLine().split("\t");
			int ic = idx(cab, "caso");
			int im = idx(cab, "modo");
			int id = idx(cab, "desde");
			int ih = idx(cab, "hasta");
			int it = idx(cab, "hora_s");
			for (String l; (l = r.readLine()) != null; ) {
				if (l.isBlank()) {
					continue;
				}
				String[] c = l.split("\t", -1);
				String modo = c[im];
				Network n = sub.computeIfAbsent(modo, m -> {
					Network s = NetworkUtils.createNetwork();
					new TransportModeNetworkFilter(red).filter(s, Set.of(m));
					return s;
				});
				LeastCostPathCalculator router = routers.computeIfAbsent(modo, m -> new SpeedyALTFactory().createPathCalculator(n, pen.coste(m, tt), tt));
				Link a = n.getLinks().get(Id.createLinkId(c[id]));
				Link b = n.getLinks().get(Id.createLinkId(c[ih]));
				if (a == null) {
					w.write(c[ic] + "\t" + modo + "\torigen_fuera_de_subred\t0\t\t\t\t\t\n");
					continue;
				}
				if (b == null) {
					w.write(c[ic] + "\t" + modo + "\tdestino_fuera_de_subred\t0\t\t\t\t\t\n");
					continue;
				}
				LeastCostPathCalculator.Path p = router.calcLeastCostPath(a, b, Double.parseDouble(c[it]), null, null);
				if (p == null) {
					nSin++;
					w.write(c[ic] + "\t" + modo + "\tsin_ruta\t0\t\t\t\t\t\n");
					continue;
				}
				nRutas++;
				StringBuilder s = new StringBuilder(a.getId().toString());
				double len = 0;
				int np = pen.penal(modo, a.getId()) > 0 ? 1 : 0;
				for (Link x : p.links) {
					s.append(';').append(x.getId());
					len += x.getLength();
					if (pen.penal(modo, x.getId()) > 0) {
						np++;
					}
				}
				if (a != b) {
					s.append(';').append(b.getId());
					if (pen.penal(modo, b.getId()) > 0) {
						np++;
					}
				}
				if (np > 0) {
					nPen++;
				}
				w.write(c[ic] + "\t" + modo + "\truta\t" + (p.links.size() + (a != b ? 2 : 1)) + "\t" + len + "\t" + p.travelTime + "\t" + p.travelCost + "\t" + np + "\t" + s + "\n");
			}
		}
		System.out.printf("{\"rutas\":%d,\"sin_ruta\":%d,\"rutas_con_enlace_penalizado\":%d,\"ms_tras_carga\":%d}%n", nRutas, nSin, nPen, System.currentTimeMillis() - inicio);
	}

	private static int idx(String[] c, String k) {
		for (int i = 0; i < c.length; i++) {
			if (c[i].equals(k)) {
				return i;
			}
		}
		throw new IllegalArgumentException("Falta columna " + k);
	}
}
