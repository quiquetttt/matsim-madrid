package org.matsim.project.madrid.ultimogiro;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.network.algorithms.TransportModeNetworkFilter;
import org.matsim.core.network.io.MatsimNetworkReader;
import org.matsim.core.router.costcalculators.OnlyTimeDependentTravelDisutility;
import org.matsim.core.router.speedy.SpeedyALTFactory;
import org.matsim.core.router.util.LeastCostPathCalculator;
import org.matsim.core.router.util.TravelDisutility;
import org.matsim.core.trafficmonitoring.FreeSpeedTravelTime;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Problema 6: consulta directa al router de MATSim 2026.0 (SpeedyALT sobre la subred modal, con DisallowedNextLinks)
 * y, a la vez, al router con la correccion del ultimo giro (RouterUltimoGiro). Coste: tiempo a velocidad libre.
 *
 * Entrada TSV: caso, modo, desde, hasta. Salida TSV: caso, modo, estado, legal, n_enlaces, tt_s, enlaces,
 * estado_c, legal_c, n_enlaces_c, tt_c, enlaces_c (las columnas _c son las del router corregido).
 *
 * Uso: Consultas network.xml.gz consultas.tsv salida.tsv
 */
public final class Consultas {

	private Consultas() {
	}

	public static void main(String[] args) throws IOException {
		Path salida = Path.of(args[2]);
		if (Files.exists(salida)) {
			throw new IllegalStateException("La salida ya existe: " + salida);
		}
		Network red = NetworkUtils.createNetwork();
		new MatsimNetworkReader(red).readFile(args[0]);
		Map<String, Network> sub = new HashMap<>();
		Map<String, LeastCostPathCalculator> r0 = new HashMap<>();
		Map<String, LeastCostPathCalculator> r1 = new HashMap<>();
		FreeSpeedTravelTime tt = new FreeSpeedTravelTime();
		TravelDisutility coste = new OnlyTimeDependentTravelDisutility(tt);
		long n = 0;
		try (BufferedReader r = Files.newBufferedReader(Path.of(args[1]), StandardCharsets.UTF_8);
			 BufferedWriter w = Files.newBufferedWriter(salida, StandardCharsets.UTF_8)) {
			w.write("caso\tmodo\testado\tlegal\tn_enlaces\ttt_s\tenlaces\testado_c\tlegal_c\tn_enlaces_c\ttt_c\tenlaces_c\n");
			r.readLine();
			for (String l; (l = r.readLine()) != null; ) {
				if (l.isBlank()) {
					continue;
				}
				String[] c = l.split("\t", -1);
				String modo = c[1];
				Network s = sub.computeIfAbsent(modo, m -> {
					Network x = NetworkUtils.createNetwork();
					new TransportModeNetworkFilter(red).filter(x, Set.of(m));
					return x;
				});
				LeastCostPathCalculator plano = r0.computeIfAbsent(modo, m -> new SpeedyALTFactory().createPathCalculator(s, coste, tt));
				LeastCostPathCalculator corr = r1.computeIfAbsent(modo, m -> new RouterUltimoGiro().createPathCalculator(s, coste, tt));
				Link a = s.getLinks().get(Id.createLinkId(c[2]));
				Link b = s.getLinks().get(Id.createLinkId(c[3]));
				w.write(c[0] + "\t" + modo + "\t");
				if (a == null || b == null) {
					w.write((a == null ? "origen_fuera_de_subred" : "destino_fuera_de_subred") + "\t\t\t\t\t\t\t\t\t\n");
					continue;
				}
				w.write(fila(a, b, plano.calcLeastCostPath(a, b, 0, null, null)) + "\t" + fila(a, b, corr.calcLeastCostPath(a, b, 0, null, null)) + "\n");
				n++;
			}
		}
		System.out.printf("{\"consultas\":%d,\"ilegales_router_estandar\":%d,\"corregidas\":%d,\"sin_ruta_legal\":%d}%n", n,
				RouterUltimoGiro.ILEGALES.get(), RouterUltimoGiro.CORREGIDAS.get(), RouterUltimoGiro.SIN_RUTA_LEGAL.get());
	}

	private static String fila(Link a, Link b, LeastCostPathCalculator.Path p) {
		if (p == null) {
			return "sin_ruta\t\t0\t\t";
		}
		List<Link> s = RouterUltimoGiro.completa(a, p, b);
		StringBuilder sb = new StringBuilder();
		for (Link x : s) {
			if (sb.length() > 0) {
				sb.append(';');
			}
			sb.append(x.getId());
		}
		return "ruta\t" + (RouterUltimoGiro.legal(s) ? 1 : 0) + "\t" + s.size() + "\t" + p.travelTime + "\t" + sb;
	}
}
