package org.matsim.project.madrid.verificacionv;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.network.algorithms.TransportModeNetworkFilter;
import org.matsim.core.network.io.MatsimNetworkReader;
import org.matsim.core.router.speedy.SpeedyALTFactory;
import org.matsim.core.router.util.LeastCostPathCalculator;
import org.matsim.core.router.costcalculators.OnlyTimeDependentTravelDisutility;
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
 * Consulta directa al router de MATSim (SpeedyALT sobre la subred modal, con DisallowedNextLinks del modo), sin QSim.
 * No hace ninguna caida al enlace mas cercano: si un enlace no esta en la subred modal lo declara.
 *
 * Entrada TSV: caso, modo, desde, hasta, hora_s. Salida TSV: caso, modo, estado, n_enlaces, longitud_m, tt_s, enlaces.
 * Estados: ruta, sin_ruta, origen_fuera_de_subred, destino_fuera_de_subred.
 *
 * Uso: RutasCatalogo network.xml.gz casos.tsv salida.tsv
 */
public final class RutasCatalogo {

	private RutasCatalogo() {
	}

	public static void main(String[] args) throws IOException {
		Path salida = Path.of(args[2]);
		if (Files.exists(salida)) {
			throw new IllegalStateException("La salida ya existe: " + salida);
		}
		Network red = NetworkUtils.createNetwork();
		new MatsimNetworkReader(red).readFile(args[0]);
		Map<String, Network> sub = new HashMap<>();
		Map<String, LeastCostPathCalculator> routers = new HashMap<>();
		FreeSpeedTravelTime tt = new FreeSpeedTravelTime();
		long inicio = System.currentTimeMillis();
		long nRutas = 0;
		long nSin = 0;
		try (BufferedReader r = Files.newBufferedReader(Path.of(args[1]), StandardCharsets.UTF_8);
			 BufferedWriter w = Files.newBufferedWriter(salida, StandardCharsets.UTF_8)) {
			w.write("caso\tmodo\testado\tn_enlaces\tlongitud_m\ttt_s\tenlaces\n");
			String[] cab = r.readLine().split("\t");
			int ic = idx(cab, "caso"), im = idx(cab, "modo"), id = idx(cab, "desde"), ih = idx(cab, "hasta"), it = idx(cab, "hora_s");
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
				LeastCostPathCalculator router = routers.computeIfAbsent(modo, m -> new SpeedyALTFactory().createPathCalculator(n, new OnlyTimeDependentTravelDisutility(tt), tt));
				Link a = n.getLinks().get(Id.createLinkId(c[id]));
				Link b = n.getLinks().get(Id.createLinkId(c[ih]));
				if (a == null) {
					w.write(c[ic] + "\t" + modo + "\torigen_fuera_de_subred\t0\t\t\t\n");
					continue;
				}
				if (b == null) {
					w.write(c[ic] + "\t" + modo + "\tdestino_fuera_de_subred\t0\t\t\t\n");
					continue;
				}
				LeastCostPathCalculator.Path p = router.calcLeastCostPath(a, b, Double.parseDouble(c[it]), null, null);
				if (p == null) {
					nSin++;
					w.write(c[ic] + "\t" + modo + "\tsin_ruta\t0\t\t\t\n");
					continue;
				}
				nRutas++;
				StringBuilder s = new StringBuilder(a.getId().toString());
				double len = 0;
				for (Link x : p.links) {
					s.append(';').append(x.getId());
					len += x.getLength();
				}
				if (a != b) {
					s.append(';').append(b.getId());
				}
				w.write(c[ic] + "\t" + modo + "\truta\t" + (p.links.size() + (a != b ? 2 : 1)) + "\t" + len + "\t" + p.travelTime + "\t" + s + "\n");
			}
		}
		System.out.printf("{\"rutas\":%d,\"sin_ruta\":%d,\"ms_tras_carga\":%d,\"memoria_usada_mb\":%d}%n", nRutas, nSin, System.currentTimeMillis() - inicio,
				(Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / (1024 * 1024));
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
