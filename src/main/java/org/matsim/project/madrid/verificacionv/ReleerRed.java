package org.matsim.project.madrid.verificacionv;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.network.algorithms.TransportModeNetworkFilter;
import org.matsim.core.network.io.MatsimNetworkReader;
import org.matsim.core.network.turnRestrictions.DisallowedNextLinks;
import org.matsim.core.network.turnRestrictions.DisallowedNextLinksUtils;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.GZIPOutputStream;

/**
 * Vuelve a cargar network.xml.gz con el lector de MATSim y vuelca lo que MATSim cree tener, para compararlo despues
 * con las tablas de origen desde otro lenguaje. Tambien carga la red filtrada por modo para comprobar que los giros
 * sobreviven al filtrado que usa el router.
 *
 * Uso: ReleerRed network.xml.gz dirSalidaNuevo
 */
public final class ReleerRed {

	private ReleerRed() {
	}

	public static void main(String[] args) throws IOException {
		Path red = Path.of(args[0]);
		Path dir = Path.of(args[1]);
		if (Files.exists(dir)) {
			throw new IllegalStateException("La salida ya existe: " + dir);
		}
		Files.createDirectories(dir);
		long t0 = System.currentTimeMillis();
		Network n = NetworkUtils.createNetwork();
		new MatsimNetworkReader(n).readFile(red.toString());
		long t1 = System.currentTimeMillis();

		try (BufferedWriter w = gz(dir.resolve("relectura_nodos.tsv.gz"))) {
			w.write("node_id\tx\ty\tosm_uid\tfamilia\n");
			for (Node x : n.getNodes().values()) {
				w.write(x.getId() + "\t" + x.getCoord().getX() + "\t" + x.getCoord().getY() + "\t" + nz(x.getAttributes().getAttribute("osm_uid")) + "\t"
						+ nz(x.getAttributes().getAttribute("familia_control")) + "\n");
			}
		}
		try (BufferedWriter w = gz(dir.resolve("relectura_enlaces.tsv.gz"))) {
			w.write("link_id\tfrom\tto\tlength\tfreespeed\tcapacity\tpermlanes\tmodes\tosm_uid\thw\tperm\n");
			for (Link l : n.getLinks().values()) {
				w.write(l.getId() + "\t" + l.getFromNode().getId() + "\t" + l.getToNode().getId() + "\t" + l.getLength() + "\t" + l.getFreespeed() + "\t" + l.getCapacity() + "\t"
						+ l.getNumberOfLanes() + "\t" + String.join(",", new TreeSet<>(l.getAllowedModes())) + "\t" + nz(l.getAttributes().getAttribute("osm_uid")) + "\t"
						+ nz(l.getAttributes().getAttribute("hw")) + "\t" + nz(l.getAttributes().getAttribute("perm")) + "\n");
			}
		}
		int secuencias = 0;
		try (BufferedWriter w = gz(dir.resolve("relectura_giros.tsv.gz"))) {
			w.write("desde\tmodo\tsecuencia\n");
			for (Link l : n.getLinks().values()) {
				DisallowedNextLinks d = NetworkUtils.getDisallowedNextLinks(l);
				if (d == null) {
					continue;
				}
				for (Map.Entry<String, List<List<Id<Link>>>> e : d.getAsMap().entrySet()) {
					for (List<Id<Link>> s : e.getValue()) {
						StringBuilder b = new StringBuilder();
						for (Id<Link> i : s) {
							b.append(b.isEmpty() ? "" : ";").append(i);
						}
						w.write(l.getId() + "\t" + e.getKey() + "\t" + b + "\n");
						secuencias++;
					}
				}
			}
		}
		StringBuilder sb = new StringBuilder();
		sb.append("{\"nodos\":").append(n.getNodes().size()).append(",\"enlaces\":").append(n.getLinks().size());
		sb.append(",\"secuencias_prohibidas\":").append(secuencias);
		sb.append(",\"capperiod_s\":").append(n.getCapacityPeriod());
		sb.append(",\"effectivecellsize\":").append(n.getEffectiveCellSize());
		sb.append(",\"effectivelanewidth\":").append(n.getEffectiveLaneWidth());
		sb.append(",\"turn_restrictions_validas\":").append(DisallowedNextLinksUtils.isValid(n));
		sb.append(",\"hasTurnRestrictions\":").append(NetworkUtils.hasTurnRestrictions(n));
		sb.append(",\"lectura_ms\":").append(t1 - t0);
		sb.append(",\"por_modo\":{");
		boolean primero = true;
		for (String m : List.of(TransportMode.car, TransportMode.motorcycle, "bus", TransportMode.walk, TransportMode.bike, TransportMode.pt)) {
			Network s = NetworkUtils.createNetwork();
			new TransportModeNetworkFilter(n).filter(s, Set.of(m));
			int sr = 0;
			int otroModo = 0;
			for (Link l : s.getLinks().values()) {
				DisallowedNextLinks d = NetworkUtils.getDisallowedNextLinks(l);
				if (d != null) {
					sr += d.getDisallowedLinkSequences(m).size();
					otroModo += d.getAsMap().keySet().stream().filter(k -> !k.equals(m)).count();
				}
			}
			sb.append(primero ? "" : ",").append("\"").append(m).append("\":{\"nodos\":").append(s.getNodes().size()).append(",\"enlaces\":").append(s.getLinks().size())
					.append(",\"secuencias\":").append(sr).append(",\"modos_ajenos_tras_filtrar\":").append(otroModo).append(",\"validas\":").append(DisallowedNextLinksUtils.isValid(s)).append("}");
			primero = false;
		}
		sb.append("}}");
		Files.writeString(dir.resolve("relectura_resumen.json"), sb.toString(), StandardCharsets.UTF_8);
		System.out.println(sb);
	}

	private static String nz(Object o) {
		return o == null ? "" : o.toString();
	}

	private static BufferedWriter gz(Path p) throws IOException {
		return new BufferedWriter(new OutputStreamWriter(new GZIPOutputStream(Files.newOutputStream(p), 1 << 16), StandardCharsets.UTF_8), 1 << 16);
	}
}
