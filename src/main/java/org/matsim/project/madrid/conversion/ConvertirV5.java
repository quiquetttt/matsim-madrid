package org.matsim.project.madrid.conversion;

import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.NetworkFactory;
import org.matsim.api.core.v01.network.Node;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.network.io.NetworkWriter;
import org.matsim.core.network.turnRestrictions.DisallowedNextLinks;
import org.matsim.core.network.turnRestrictions.DisallowedNextLinksUtils;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.GZIPInputStream;

/**
 * Problema 9b (19-11-2026): copia de f4.ConvertirV4 (V v4 aprobada) con dos cambios: paquete b9 y version_logica configurable
 * (sexto argumento; por defecto "V-9B-20261119-v5"). Convierte las tablas de V v5 a un network.xml.gz de MATSim 2026.0.
 *
 * Deriva de verificacionv.ConvertirVaMatsim (que no se modifica). Diferencias: las columnas de atributos son
 * genericas (prefijo "s:" texto, "d:" numero; las celdas vacias no se escriben) y la tabla ya viene filtrada
 * (solo enlaces con algun modo y nodos con algun enlace). No conecta nada por proximidad. Los giros y los
 * movimientos prohibidos en barreras se escriben como DisallowedNextLinks por modo. Falla si la salida existe.
 *
 * Uso: ConvertirV5 tablasDir salida.xml.gz nombreRed fuenteSha256 [--sin-giros]
 * Tablas: nodos.tsv.gz (node_id, x, y, ...), enlaces.tsv.gz (link_id, from, to, length, freespeed, capacity,
 * permlanes, modes, ...), giros.tsv.gz (modo, desde, secuencia, osm_uid, restriccion).
 */
public final class ConvertirV5 {

	private ConvertirV5() {
	}

	public static void main(String[] args) throws IOException {
		Path tablas = Path.of(args[0]);
		Path salida = Path.of(args[1]);
		boolean sinGiros = args.length > 4 && "--sin-giros".equals(args[4]);   // args[5] opcional: version_logica
		if (Files.exists(salida)) {
			throw new IllegalStateException("La salida ya existe y no se sobrescribe: " + salida);
		}
		Files.createDirectories(salida.toAbsolutePath().getParent());
		Network net = NetworkUtils.createNetwork();
		net.setCapacityPeriod(3600.0);
		net.setEffectiveCellSize(7.5);
		net.setEffectiveLaneWidth(3.75);
		net.setName(args[2]);
		net.getAttributes().putAttribute("fuente_sha256", args[3]);
		net.getAttributes().putAttribute("version_logica", args.length > 5 ? args[5] : "V-9B-20261119-v5");
		net.getAttributes().putAttribute("crs", "EPSG:25830");
		NetworkFactory fac = net.getFactory();

		int nNodos = 0;
		try (BufferedReader r = abrir(tablas.resolve("nodos.tsv.gz"))) {
			String[] cab = r.readLine().split("\t", -1);
			Map<String, Integer> h = cabecera(cab);
			for (String l; (l = r.readLine()) != null; ) {
				String[] c = l.split("\t", -1);
				Node n = fac.createNode(Id.createNodeId(c[h.get("node_id")]),
						new Coord(Double.parseDouble(c[h.get("x")]), Double.parseDouble(c[h.get("y")])));
				atributos(cab, c, n.getAttributes());
				net.addNode(n);
				nNodos++;
			}
		}
		int nEnlaces = 0;
		Map<String, Integer> porModo = new TreeMap<>();
		try (BufferedReader r = abrir(tablas.resolve("enlaces.tsv.gz"))) {
			String[] cab = r.readLine().split("\t", -1);
			Map<String, Integer> h = cabecera(cab);
			for (String l; (l = r.readLine()) != null; ) {
				String[] c = l.split("\t", -1);
				String id = c[h.get("link_id")];
				Node from = requerir(net.getNodes().get(Id.createNodeId(c[h.get("from")])), c[h.get("from")]);
				Node to = requerir(net.getNodes().get(Id.createNodeId(c[h.get("to")])), c[h.get("to")]);
				Link k = fac.createLink(Id.createLinkId(id), from, to);
				k.setLength(positivo(c[h.get("length")], "length", id));
				k.setFreespeed(positivo(c[h.get("freespeed")], "freespeed", id));
				k.setCapacity(positivo(c[h.get("capacity")], "capacity", id));
				k.setNumberOfLanes(positivo(c[h.get("permlanes")], "permlanes", id));
				Set<String> modos = new HashSet<>();
				String m = c[h.get("modes")];
				if (m.isEmpty()) {
					throw new IllegalStateException("Enlace sin modos en la tabla filtrada: " + id);
				}
				for (String s : m.split(",")) {
					modos.add(s.intern());
					porModo.merge(s, 1, Integer::sum);
				}
				k.setAllowedModes(modos);
				atributos(cab, c, k.getAttributes());
				net.addLink(k);
				nEnlaces++;
			}
		}
		int aceptadas = 0;
		int rechazadas = 0;
		List<String> rechazos = new ArrayList<>();
		if (!sinGiros) {
			Map<Id<Link>, DisallowedNextLinks> dnl = new LinkedHashMap<>();
			try (BufferedReader r = abrir(tablas.resolve("giros.tsv.gz"))) {
				Map<String, Integer> h = cabecera(r.readLine().split("\t", -1));
				for (String l; (l = r.readLine()) != null; ) {
					String[] c = l.split("\t", -1);
					Id<Link> desde = Id.createLinkId(c[h.get("desde")]);
					if (!net.getLinks().containsKey(desde)) {
						throw new IllegalStateException("Giro con enlace inexistente: " + l);
					}
					List<Id<Link>> seq = new ArrayList<>();
					for (String s : c[h.get("secuencia")].split(";")) {
						Id<Link> id = Id.createLinkId(s);
						if (!net.getLinks().containsKey(id)) {
							throw new IllegalStateException("Giro con enlace inexistente: " + l);
						}
						seq.add(id);
					}
					boolean ok = dnl.computeIfAbsent(desde, x -> new DisallowedNextLinks()).addDisallowedLinkSequence(c[h.get("modo")], seq);
					if (ok) {
						aceptadas++;
					} else {
						rechazadas++;
						if (rechazos.size() < 200) {
							rechazos.add(l);
						}
					}
				}
			}
			dnl.forEach((id, d) -> NetworkUtils.setDisallowedNextLinks(net.getLinks().get(id), d));
			if (!DisallowedNextLinksUtils.isValid(net)) {
				throw new IllegalStateException("DisallowedNextLinksUtils.isValid devuelve false; vease el log");
			}
		}
		new NetworkWriter(net).write(salida.toString());
		System.out.printf("{\"red\":\"%s\",\"nodos\":%d,\"enlaces\":%d,\"modos\":\"%s\",\"giros_aceptados\":%d,\"giros_duplicados_o_rechazados\":%d}%n",
				args[2], nNodos, nEnlaces, porModo, aceptadas, rechazadas);
		rechazos.forEach(s -> System.out.println("RECHAZADO\t" + s));
	}

	private static void atributos(String[] cab, String[] c, org.matsim.utils.objectattributes.attributable.Attributes a) {
		for (int i = 0; i < cab.length; i++) {
			if (c[i].isEmpty()) {
				continue;
			}
			if (cab[i].startsWith("s:")) {
				a.putAttribute(cab[i].substring(2), c[i]);
			} else if (cab[i].startsWith("d:")) {
				a.putAttribute(cab[i].substring(2), Double.parseDouble(c[i]));
			}
		}
	}

	private static BufferedReader abrir(Path p) throws IOException {
		return new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(p), 1 << 16), StandardCharsets.UTF_8), 1 << 16);
	}

	private static Map<String, Integer> cabecera(String[] c) {
		Map<String, Integer> m = new LinkedHashMap<>();
		for (int i = 0; i < c.length; i++) {
			m.put(c[i], i);
		}
		return m;
	}

	private static Node requerir(Node n, String id) {
		if (n == null) {
			throw new IllegalStateException("Nodo inexistente: " + id);
		}
		return n;
	}

	private static double positivo(String s, String campo, String id) {
		double v = Double.parseDouble(s);
		if (!(v > 0) || Double.isInfinite(v) || Double.isNaN(v)) {
			throw new IllegalStateException("Atributo obligatorio invalido " + campo + "=" + s + " en " + id);
		}
		return v;
	}
}
