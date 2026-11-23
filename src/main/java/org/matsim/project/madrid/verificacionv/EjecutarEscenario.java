package org.matsim.project.madrid.verificacionv;

import org.matsim.api.core.v01.Scenario;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.controler.Controler;
import org.matsim.core.controler.OutputDirectoryHierarchy;
import org.matsim.core.scenario.ScenarioUtils;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Lanzador del experimento. A diferencia de los ejemplos del repositorio, nunca usa deleteDirectoryIfExists: fija
 * failIfDirectoryExists y rechaza por adelantado una salida existente. Guarda guardia y recursos en la salida.
 *
 * Uso: EjecutarEscenario config.xml --salida dirNuevo [--guardia|--sin-guardia] [--semilla N] [--hilos N] [--iter N]
 */
public final class EjecutarEscenario {

	private EjecutarEscenario() {
	}

	public static void main(String[] a) throws IOException {
		String cfg = a[0];
		String salida = null;
		boolean guardia = true;
		Long semilla = null;
		Integer hilos = null;
		Integer iter = null;
		for (int i = 1; i < a.length; i++) {
			switch (a[i]) {
				case "--salida" -> salida = a[++i];
				case "--guardia" -> guardia = true;
				case "--sin-guardia" -> guardia = false;
				case "--semilla" -> semilla = Long.parseLong(a[++i]);
				case "--hilos" -> hilos = Integer.parseInt(a[++i]);
				case "--iter" -> iter = Integer.parseInt(a[++i]);
				default -> throw new IllegalArgumentException(a[i]);
			}
		}
		if (salida == null) {
			throw new IllegalArgumentException("Falta --salida");
		}
		if (Files.exists(Path.of(salida))) {
			throw new IllegalStateException("La salida ya existe y no se reutiliza: " + salida);
		}
		Config config = ConfigUtils.loadConfig(cfg);
		config.controller().setOutputDirectory(salida);
		config.controller().setOverwriteFileSetting(OutputDirectoryHierarchy.OverwriteFileSetting.failIfDirectoryExists);
		if (semilla != null) {
			config.global().setRandomSeed(semilla);
		}
		if (hilos != null) {
			config.global().setNumberOfThreads(hilos);
			config.qsim().setNumberOfThreads(hilos);
		}
		if (iter != null) {
			config.controller().setLastIteration(iter);
		}
		long t0 = System.currentTimeMillis();
		Scenario sc = ScenarioUtils.loadScenario(config);
		long t1 = System.currentTimeMillis();
		Controler c = new Controler(sc);
		GuardiaGirosQSim g = null;
		if (guardia) {
			g = new GuardiaGirosQSim(sc);
			GuardiaGirosQSim.instalar(c, sc, g);
		}
		c.run();
		long t2 = System.currentTimeMillis();
		long pico = 0;
		for (MemoryPoolMXBean b : ManagementFactory.getMemoryPoolMXBeans()) {
			if (b.getType() == MemoryType.HEAP) {
				pico += b.getPeakUsage().getUsed();
			}
		}
		String json = "{\"carga_ms\":" + (t1 - t0) + ",\"controler_ms\":" + (t2 - t1) + ",\"pico_heap_mb\":" + pico / (1024 * 1024)
				+ ",\"max_heap_mb\":" + Runtime.getRuntime().maxMemory() / (1024 * 1024) + ",\"procesadores\":" + Runtime.getRuntime().availableProcessors()
				+ ",\"semilla\":" + config.global().getRandomSeed() + ",\"hilos_global\":" + config.global().getNumberOfThreads() + ",\"hilos_qsim\":" + config.qsim().getNumberOfThreads()
				+ ",\"guardia\":" + guardia + (g == null ? "" : ",\"guardia_comprobaciones\":" + g.comprobaciones + ",\"guardia_abortos_modo\":" + g.abortosModo + ",\"guardia_abortos_giro\":" + g.abortosGiro)
				+ ",\"java\":\"" + System.getProperty("java.version") + "\"}";
		Files.writeString(Path.of(salida, "recursos_ejecucion.json"), json, StandardCharsets.UTF_8);
		if (g != null) {
			Files.write(Path.of(salida, "guardia_registro.tsv"), g.registro, StandardCharsets.UTF_8);
		}
		System.out.println(json);
	}
}
