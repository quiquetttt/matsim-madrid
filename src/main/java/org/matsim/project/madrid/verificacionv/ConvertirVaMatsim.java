package org.matsim.project.madrid.verificacionv;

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
 * Convierte las tablas experimentales derivadas de V a un network.xml.gz de MATSim 2026.0.
 *
 * Reglas del experimento: conserva todos los nodos y enlaces de V aunque no tengan ningun modo autorizado; no conecta
 * nada por proximidad; los modos salen solo de los permisos "si"; los giros resueltos se escriben como
 * DisallowedNextLinks por modo. Falla si la salida ya existe. Demostracion tecnica sin validacion regional.
 *
 * Uso: ConvertirVaMatsim tablasDir salida.xml.gz variante(E0|E1|E2) atributos(completos|minimos) fuenteSha256
 *      [--sin-giros]
 */
public final class ConvertirVaMatsim {

	private ConvertirVaMatsim() {
	}

	public static void main(String[] args) throws IOException {
		Path tablas = Path.of(args[0]);
		Path salida = Path.of(args[1]);
		String variante = args[2];
		boolean completos = "completos".equals(args[3]);
		String sha = args[4];
		boolean sinGiros = args.length > 5 && "--sin-giros".equals(args[5]);
		if (Files.exists(salida)) {
			throw new IllegalStateException("La salida ya existe y no se sobrescribe: " + salida);
		}
		Files.createDirectories(salida.toAbsolutePath().getParent());

		Network net = NetworkUtils.createNetwork();
		net.setCapacityPeriod(3600.0);
		net.setEffectiveCellSize(7.5);
		net.setEffectiveLaneWidth(3.75);
		net.setName("V-CONTROLES-20261105-v2 escenario tecnico " + variante + " (demostracion_sintetica)");
		net.getAttributes().putAttribute("fuente_sha256", sha);
		net.getAttributes().putAttribute("version_logica", "V-CONTROLES-20261105-v2");
		net.getAttributes().putAttribute("variante_parametros", variante);
		net.getAttributes().putAttribute("demostracion_sintetica", Boolean.TRUE);
		net.getAttributes().putAttribute("crs", "EPSG:25830");
		NetworkFactory fac = net.getFactory();

		int nNodos = 0;
		try (BufferedReader r = abrir(tablas.resolve("nodos_experimental.tsv.gz"))) {
			Map<String, Integer> h = cabecera(r.readLine());
			for (String l; (l = r.readLine()) != null; ) {
				String[] c = l.split("\t", -1);
				Node n = fac.createNode(Id.createNodeId(c[h.get("node_id")]),
						new Coord(Double.parseDouble(c[h.get("x")]), Double.parseDouble(c[h.get("y")])));
				if (completos) {
					n.getAttributes().putAttribute("osm_uid", c[h.get("osm_uid")]);
					String fam = c[h.get("familia")];
					if (!fam.isEmpty()) {
						n.getAttributes().putAttribute("familia_control", fam);
					}
				}
				net.addNode(n);
				nNodos++;
			}
		}

		String colFs = "E0".equals(variante) ? "freespeed" : "fs_" + variante;
		String colCap = "E0".equals(variante) ? "capacity" : "cap_" + variante;
		int nEnlaces = 0;
		int sinModo = 0;
		Map<String, Integer> porModo = new TreeMap<>();
		try (BufferedReader r = abrir(tablas.resolve("enlaces_experimental.tsv.gz"))) {
			Map<String, Integer> h = cabecera(r.readLine());
			for (String l; (l = r.readLine()) != null; ) {
				String[] c = l.split("\t", -1);
				Node from = requerir(net.getNodes().get(Id.createNodeId(c[h.get("from")])), c[h.get("from")]);
				Node to = requerir(net.getNodes().get(Id.createNodeId(c[h.get("to")])), c[h.get("to")]);
				Link k = fac.createLink(Id.createLinkId(c[h.get("link_id")]), from, to);
				k.setLength(positivo(c[h.get("length")], "length", c[h.get("link_id")]));
				k.setFreespeed(positivo(c[h.get(colFs)], "freespeed", c[h.get("link_id")]));
				k.setCapacity(positivo(c[h.get(colCap)], "capacity", c[h.get("link_id")]));
				k.setNumberOfLanes(positivo(c[h.get("permlanes")], "permlanes", c[h.get("link_id")]));
				Set<String> modos = new HashSet<>();
				String m = c[h.get("modes")];
				if (!m.isEmpty()) {
					for (String s : m.split(",")) {
						modos.add(s.intern());
						porModo.merge(s, 1, Integer::sum);
					}
				} else {
					sinModo++;
				}
				k.setAllowedModes(modos);
				k.getAttributes().putAttribute("osm_uid", c[h.get("osm_uid")]);
				k.getAttributes().putAttribute("hw", c[h.get("hw")]);
				k.getAttributes().putAttribute("perm", c[h.get("perm")]);
				if (completos) {
					k.getAttributes().putAttribute("v_legal_km_h", Double.parseDouble(c[h.get("v_legal_km_h")]));
					k.getAttributes().putAttribute("fs_src", c[h.get("fs_src")]);
					k.getAttributes().putAttribute("ln_src", c[h.get("ln_src")]);
					k.getAttributes().putAttribute("cap_src", c[h.get("cap_src")]);
					k.getAttributes().putAttribute("urbano_hip", Integer.parseInt(c[h.get("urbano")]));
				}
				net.addLink(k);
				nEnlaces++;
			}
		}

		int aceptadas = 0;
		int rechazadas = 0;
		List<String> rechazos = new ArrayList<>();
		if (!sinGiros) {
			Map<Id<Link>, DisallowedNextLinks> dnl = new LinkedHashMap<>();
			try (BufferedReader r = abrir(tablas.resolve("giros_experimental.tsv.gz"))) {
				Map<String, Integer> h = cabecera(r.readLine());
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
		System.out.printf("{\"variante\":\"%s\",\"nodos\":%d,\"enlaces\":%d,\"enlaces_sin_modo\":%d,\"modos\":\"%s\",\"giros_aceptados\":%d,\"giros_duplicados_o_rechazados\":%d}%n",
				variante, nNodos, nEnlaces, sinModo, porModo, aceptadas, rechazadas);
		rechazos.forEach(s -> System.out.println("RECHAZADO\t" + s));
	}

	private static BufferedReader abrir(Path p) throws IOException {
		return new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(p), 1 << 16), StandardCharsets.UTF_8), 1 << 16);
	}

	private static Map<String, Integer> cabecera(String l) {
		Map<String, Integer> m = new LinkedHashMap<>();
		String[] c = l.split("\t", -1);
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
		if (!(v > 0) || Double.isInfinite(v)) {
			throw new IllegalStateException("Atributo obligatorio invalido " + campo + "=" + s + " en " + id);
		}
		return v;
	}
}
