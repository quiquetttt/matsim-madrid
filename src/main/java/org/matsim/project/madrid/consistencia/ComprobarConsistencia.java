package org.matsim.project.madrid.consistencia;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.network.algorithms.TransportModeNetworkFilter;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Problema 8 (componentes de V v3): reproduce, sin poblacion, la comprobacion de consistencia de red que hace MATSim 2026.0
 * al crear el router de cada modo (networkRouteConsistencyCheck = abortOnInconsistency): se extrae la subred del modo y se
 * limpia con NetworkUtils.cleanNetwork (que, si hay DisallowedNextLinks, usa TurnRestrictionsNetworkCleaner sobre la red
 * coloreada: los giros y las barreras cuentan). Si la limpieza quita algun enlace o nodo, MATSim abortaria.
 * Con un cuarto argumento escribe todos los enlaces que quitaria la limpieza (modo, enlace).
 *
 * Uso: ComprobarConsistencia network.xml.gz salida.json car,motorcycle,bus
 */
public final class ComprobarConsistencia {

	private ComprobarConsistencia() {
	}

	public static void main(String[] a) throws Exception {
		String red = a[0];
		Path salida = Path.of(a[1]);
		String[] modos = a[2].split(",");
		StringBuilder j = new StringBuilder("{\n \"red\": \"").append(red.replace("\\", "/")).append("\",\n \"modos\": {");
		boolean primero = true;
		boolean todo = true;
		List<String> todos = new ArrayList<>();
		todos.add("modo	link_id");
		for (String m : modos) {
			Network net = NetworkUtils.readNetwork(red);
			Network sub = NetworkUtils.createNetwork();
			new TransportModeNetworkFilter(net).filter(sub, Set.of(m));
			int enlaces = sub.getLinks().size();
			int nodos = sub.getNodes().size();
			Set<Id<Link>> antes = new HashSet<>(sub.getLinks().keySet());
			NetworkUtils.cleanNetwork(sub, Set.of(m));
			antes.removeAll(sub.getLinks().keySet());
			for (Id<Link> id : antes) {
				todos.add(m + "	" + id);
			}
			List<String> ej = new ArrayList<>();
			for (Id<Link> id : antes) {
				if (ej.size() >= 30) break;
				ej.add("\"" + id + "\"");
			}
			boolean ok = antes.isEmpty() && sub.getNodes().size() == nodos;
			todo &= ok;
			j.append(primero ? "" : ",").append("\n  \"").append(m).append("\": {\"enlaces\": ").append(enlaces).append(", \"nodos\": ").append(nodos)
					.append(", \"enlaces_que_quitaria_la_limpieza\": ").append(antes.size()).append(", \"nodos_que_quitaria\": ").append(nodos - sub.getNodes().size())
					.append(", \"matsim_aceptaria\": ").append(ok).append(", \"ejemplos\": [").append(String.join(",", ej)).append("]}");
			primero = false;
			System.out.println(m + ": enlaces " + enlaces + ", la limpieza quitaria " + antes.size() + (ok ? " -> CONSISTENTE" : " -> MATSim abortaria"));
		}
		j.append("\n },\n \"todos_consistentes\": ").append(todo).append("\n}\n");
		Files.writeString(salida, j.toString(), StandardCharsets.UTF_8);
		if (a.length > 3) {
			Files.write(Path.of(a[3]), todos, StandardCharsets.UTF_8);
		}
	}
}
