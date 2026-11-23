package org.matsim.project.madrid.permisos;

import org.matsim.api.core.v01.Scenario;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.controler.Controler;
import org.matsim.core.controler.OutputDirectoryHierarchy;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.project.madrid.verificacionv.GuardiaGirosQSim;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Lanzador del prototipo de permisos: igual que verificacionv.EjecutarEscenario (salida nueva obligatoria, guardia de
 * giros y modos en QSim), mas el coste con penalizacion de acceso finalista para cada modo de red.
 *
 * Uso: EjecutarPermisos config.xml --salida dirNuevo [--red network.xml.gz] [--planes plans.xml.gz]
 *      [--penal penalizados.tsv] [--sin-guardia]
 */
public final class EjecutarPermisos {

	private EjecutarPermisos() {
	}

	public static void main(String[] a) throws IOException {
		String salida = null;
		String red = null;
		String planes = null;
		String penal = null;
		boolean guardia = true;
		for (int i = 1; i < a.length; i++) {
			if (a[i].equals("--salida")) {
				salida = a[++i];
			} else if (a[i].equals("--red")) {
				red = a[++i];
			} else if (a[i].equals("--planes")) {
				planes = a[++i];
			} else if (a[i].equals("--penal")) {
				penal = a[++i];
			} else if (a[i].equals("--sin-guardia")) {
				guardia = false;
			} else if (a[i].equals("--guardia")) {
				guardia = true;
			} else {
				throw new IllegalArgumentException(a[i]);
			}
		}
		if (salida == null || Files.exists(Path.of(salida))) {
			throw new IllegalStateException("Falta --salida o ya existe: " + salida);
		}
		Config config = ConfigUtils.loadConfig(a[0]);
		config.controller().setOutputDirectory(salida);
		config.controller().setOverwriteFileSetting(OutputDirectoryHierarchy.OverwriteFileSetting.failIfDirectoryExists);
		if (red != null) {
			config.network().setInputFile(Path.of(red).toAbsolutePath().toString());
		}
		if (planes != null) {
			config.plans().setInputFile(Path.of(planes).toAbsolutePath().toString());
		}
		long t0 = System.currentTimeMillis();
		Scenario sc = ScenarioUtils.loadScenario(config);
		PenalizacionAcceso pen = penal == null ? PenalizacionAcceso.vacia() : PenalizacionAcceso.cargar(sc.getNetwork(), Path.of(penal));
		Controler c = new Controler(sc);
		c.addOverridingModule(new AbstractModule() {
			@Override
			public void install() {
				for (String m : config.routing().getNetworkModes()) {
					addTravelDisutilityFactoryBinding(m).toInstance(pen.fabrica(m));
				}
			}
		});
		GuardiaGirosQSim g = null;
		if (guardia) {
			g = new GuardiaGirosQSim(sc);
			GuardiaGirosQSim.instalar(c, sc, g);
		}
		c.run();
		StringBuilder j = new StringBuilder("{\"ms\":" + (System.currentTimeMillis() - t0) + ",\"guardia\":" + guardia);
		for (String m : config.routing().getNetworkModes()) {
			j.append(",\"penalizados_").append(m).append("\":").append(pen.enlaces(m));
		}
		if (g != null) {
			j.append(",\"guardia_comprobaciones\":").append(g.comprobaciones).append(",\"guardia_abortos_modo\":").append(g.abortosModo).append(",\"guardia_abortos_giro\":").append(g.abortosGiro);
			Files.write(Path.of(salida, "guardia_registro.tsv"), g.registro, StandardCharsets.UTF_8);
		}
		j.append("}");
		Files.writeString(Path.of(salida, "recursos_ejecucion.json"), j.toString(), StandardCharsets.UTF_8);
		System.out.println(j);
	}
}
