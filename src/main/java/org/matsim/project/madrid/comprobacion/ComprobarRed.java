package org.matsim.project.madrid.comprobacion;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.network.NetworkChangeEvent;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.network.turnRestrictions.DisallowedNextLinks;
import org.matsim.core.network.turnRestrictions.DisallowedNextLinksUtils;
import org.matsim.core.scenario.ScenarioUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Integracion V v3: carga un network.xml.gz con el lector estandar de MATSim 2026.0 (ScenarioUtils.loadScenario) y
 * comprueba su integridad: atributos imposibles, nodos sin enlaces, bucles, enlaces paralelos, validez de
 * DisallowedNextLinks y, si se da, el fichero de NetworkChangeEvents (red dependiente del tiempo).
 *
 * Uso: ComprobarRed network.xml.gz salida.json [networkChangeEvents.xml]
 */
public final class ComprobarRed {

	private ComprobarRed() {
	}

	public static void main(String[] a) throws IOException {
		Config config = ConfigUtils.createConfig();
		config.global().setCoordinateSystem("EPSG:25830");
		config.network().setInputFile(Path.of(a[0]).toAbsolutePath().toString());
		if (a.length > 2) {
			config.network().setTimeVariantNetwork(true);
			config.network().setChangeEventsInputFile(Path.of(a[2]).toAbsolutePath().toString());
		}
		long t0 = System.currentTimeMillis();
		Scenario sc = ScenarioUtils.loadScenario(config);
		Network net = sc.getNetwork();
		long ms = System.currentTimeMillis() - t0;
		int malLong = 0, malVel = 0, malCap = 0, malCarr = 0, sinModo = 0, bucles = 0, velAlta = 0, capBaja = 0;
		Map<String, Integer> porModo = new TreeMap<>();
		Set<String> pares = new HashSet<>();
		int paralelos = 0;
		int conDnl = 0;
		long secuencias = 0;
		for (Link l : net.getLinks().values()) {
			if (!(l.getLength() > 0) || Double.isInfinite(l.getLength())) malLong++;
			if (!(l.getFreespeed() > 0) || Double.isInfinite(l.getFreespeed())) malVel++;
			if (l.getFreespeed() > 130 / 3.6 + 1e-6) velAlta++;
			if (!(l.getCapacity() > 0) || Double.isInfinite(l.getCapacity())) malCap++;
			if (l.getCapacity() < 100) capBaja++;
			if (!(l.getNumberOfLanes() >= 1)) malCarr++;
			if (l.getAllowedModes().isEmpty()) sinModo++;
			if (l.getFromNode() == l.getToNode()) bucles++;
			for (String m : l.getAllowedModes()) porModo.merge(m, 1, Integer::sum);
			if (!pares.add(l.getFromNode().getId() + ">" + l.getToNode().getId())) paralelos++;
			DisallowedNextLinks d = NetworkUtils.getDisallowedNextLinks(l);
			if (d != null) {
				conDnl++;
				for (List<List<Id<Link>>> v : d.getAsMap().values()) secuencias += v.size();
			}
		}
		int sueltos = 0, sinEntrada = 0, sinSalida = 0;
		for (Node n : net.getNodes().values()) {
			if (n.getInLinks().isEmpty() && n.getOutLinks().isEmpty()) sueltos++;
			else if (n.getInLinks().isEmpty()) sinEntrada++;
			else if (n.getOutLinks().isEmpty()) sinSalida++;
		}
		boolean dnlOk = DisallowedNextLinksUtils.isValid(net);
		int cambios = 0;
		if (a.length > 2) {
			for (NetworkChangeEvent e : NetworkUtils.getNetworkChangeEvents(net)) cambios++;
		}
		StringBuilder horario = new StringBuilder();
		if (a.length > 3) {
			// valores de un enlace con horario a varias horas (comprueba unidades y efecto de los NetworkChangeEvents)
			Link l = net.getLinks().get(Id.createLinkId(a[3]));
			for (double h : new double[]{3, 8, 12, 15, 23}) {
				horario.append(horario.length() == 0 ? "" : ",").append("\"").append((int) h).append("h\":{\"freespeed_m_s\":").append(l.getFreespeed(h * 3600))
						.append(",\"capacidad_veh_h\":").append(Math.round(l.getFlowCapacityPerSec(h * 3600) * 3600 * 100) / 100.0).append("}");
			}
		}
		String json = "{\"red\":\"" + Path.of(a[0]).getFileName() + (a.length > 3 ? "\",\"enlace_con_horario\":\"" + a[3] + "\",\"valores_por_hora\":{" + horario + "},\"x\":\"" : "") + "\",\"carga_ms\":" + ms + ",\"nodos\":" + net.getNodes().size() + ",\"enlaces\":" + net.getLinks().size()
				+ ",\"modos\":\"" + porModo + "\",\"longitud_invalida\":" + malLong + ",\"velocidad_invalida\":" + malVel + ",\"velocidad_mayor_130_kmh\":" + velAlta
				+ ",\"capacidad_invalida\":" + malCap + ",\"capacidad_menor_100\":" + capBaja + ",\"carriles_menor_1\":" + malCarr + ",\"enlaces_sin_modo\":" + sinModo
				+ ",\"bucles\":" + bucles + ",\"enlaces_paralelos_mismo_par_de_nodos\":" + paralelos + ",\"nodos_sin_enlaces\":" + sueltos + ",\"nodos_sin_entrada\":" + sinEntrada
				+ ",\"nodos_sin_salida\":" + sinSalida + ",\"enlaces_con_DisallowedNextLinks\":" + conDnl + ",\"secuencias_prohibidas\":" + secuencias
				+ ",\"DisallowedNextLinks_valido\":" + dnlOk + ",\"network_change_events\":" + cambios + "}";
		Files.writeString(Path.of(a[1]), json, StandardCharsets.UTF_8);
		System.out.println(json);
	}
}
