package org.matsim.project.madrid.ultimogiro;

import org.matsim.api.core.v01.Scenario;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.controler.Controler;
import org.matsim.core.controler.OutputDirectoryHierarchy;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.project.madrid.permisos.PenalizacionAcceso;
import org.matsim.project.madrid.verificacionv.GuardiaGirosQSim;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Problema 6: lanzador de las pruebas. Es v3.Ejecutar de la integracion (que no se modifica) mas la opcion
 * --ultimo-giro, que sustituye el router por RouterUltimoGiro (SpeedyALT con comprobacion de la ruta completa).
 *
 * Uso: Ejecutar config.xml --salida dirNuevo [--penal penalizados.tsv] [--sin-guardia] [--semilla N] [--ultimo-giro]
 */
public final class Ejecutar {

	private Ejecutar() {
	}

	public static void main(String[] a) throws IOException {
		String salida = null;
		String penal = null;
		boolean guardia = true;
		boolean ultimo = false;
		Long semilla = null;
		for (int i = 1; i < a.length; i++) {
			switch (a[i]) {
				case "--salida" -> salida = a[++i];
				case "--penal" -> penal = a[++i];
				case "--sin-guardia" -> guardia = false;
				case "--ultimo-giro" -> ultimo = true;
				case "--semilla" -> semilla = Long.parseLong(a[++i]);
				default -> throw new IllegalArgumentException(a[i]);
			}
		}
		if (salida == null || Files.exists(Path.of(salida))) {
			throw new IllegalStateException("Falta --salida o ya existe: " + salida);
		}
		Config config = ConfigUtils.loadConfig(a[0]);
		config.controller().setOutputDirectory(salida);
		config.controller().setOverwriteFileSetting(OutputDirectoryHierarchy.OverwriteFileSetting.failIfDirectoryExists);
		if (semilla != null) {
			config.global().setRandomSeed(semilla);
		}
		Scenario sc = ScenarioUtils.loadScenario(config);
		PenalizacionAcceso pen = penal == null ? PenalizacionAcceso.vacia() : PenalizacionAcceso.cargar(sc.getNetwork(), Path.of(penal));
		Controler c = new Controler(sc);
		final boolean conPenal = penal != null;
		final boolean conUltimo = ultimo;
		c.addOverridingModule(new AbstractModule() {
			@Override
			public void install() {
				if (conPenal) {
					for (String m : config.routing().getNetworkModes()) {
						addTravelDisutilityFactoryBinding(m).toInstance(pen.fabrica(m));
					}
				}
				if (conUltimo) {
					bindLeastCostPathCalculatorFactory().toInstance(new RouterUltimoGiro());
				}
			}
		});
		GuardiaGirosQSim g = null;
		if (guardia) {
			g = new GuardiaGirosQSim(sc);
			GuardiaGirosQSim.instalar(c, sc, g);
		}
		c.run();
		StringBuilder j = new StringBuilder("{\"guardia\":" + guardia + ",\"ultimo_giro\":" + ultimo + ",\"semilla\":" + config.global().getRandomSeed());
		j.append(",\"router_consultas\":").append(RouterUltimoGiro.CONSULTAS.get()).append(",\"router_ilegales\":").append(RouterUltimoGiro.ILEGALES.get())
				.append(",\"router_corregidas\":").append(RouterUltimoGiro.CORREGIDAS.get()).append(",\"router_sin_ruta_legal\":").append(RouterUltimoGiro.SIN_RUTA_LEGAL.get());
		if (g != null) {
			j.append(",\"guardia_comprobaciones\":").append(g.comprobaciones).append(",\"guardia_abortos_modo\":").append(g.abortosModo)
					.append(",\"guardia_abortos_giro\":").append(g.abortosGiro);
			Files.write(Path.of(salida, "guardia_registro.tsv"), g.registro, StandardCharsets.UTF_8);
		}
		j.append("}");
		Files.writeString(Path.of(salida, "recursos_ejecucion.json"), j.toString(), StandardCharsets.UTF_8);
		System.out.println(j);
	}
}
