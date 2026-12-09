package org.matsim.project.madrid.peatonal;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.population.Population;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.controler.Controler;
import org.matsim.core.controler.OutputDirectoryHierarchy;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.pt.config.TransitConfigGroup;
import org.matsim.project.madrid.permisos.PenalizacionAcceso;
import org.matsim.project.madrid.ultimogiro.RouterUltimoGiro;
import org.matsim.project.madrid.verificacionv.GuardiaGirosQSim;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Lanzador de la fase P. Es ultimogiro.Ejecutar (que no se modifica) mas el andar por P.
 *
 * Uso: EjecutarP config.xml --salida dirNuevo [--penal penalizados.tsv] [--sin-guardia] [--semilla N] [--ultimo-giro]
 *                [--p-v-a-p v_a_p.tsv --p-paradas paradas_a_p.tsv [--p-escala-tiempo f] [--p-tope-a-pie m] [--p-tope-acceso m]
 *                 [--p-transbordo recta|P:umbral_s] [--p-acceso recta|P:umbral_s:ampliacion_s] [--p-factor-andar f]
 *                 [--p-registro-decisiones]]
 *
 * Por defecto P v2: tope de 3948 m medido por el camino de P, para el viaje entero a pie y para el acceso y la salida
 * de una parada (--p-tope-acceso lo cambia solo para el acceso y la salida); transbordos por P a 187 s (pide
 * transitRouter.maxBeelineWalkConnectionDistance = 0) y acceso por P a 970 s con ampliacion de 149 s. Con
 * --p-tope-a-pie 0 no hay tope. Con --p-factor-andar inf nunca se anda el viaje entero si hay ruta de transporte publico.
 * Con --p-sin-autobus-si-se-anda-mas no se coge el transporte publico si con el se anda lo mismo o mas que yendo a pie.
 * --retirar-personas archivo retira antes de empezar a las personas de la lista (con o sin P).
 * Con --tp-subir-cualquier-linea el viajero sube a cualquier linea que pare en su bajada, no solo a la de su plan
 * (transit.boardingAcceptance = checkStopOnly, que en MATSim 2026.0 no se puede poner en el XML). Sin ella, como siempre
 * (checkLineAndStop).
 *
 * Sin las dos opciones --p-*, andar sigue teletransportado como en la ola 4 (sirve de control con la misma red V + P).
 * Al terminar escribe recursos_ejecucion.json con los contadores del router, de la guardia y de P, el tiempo de reloj y
 * la memoria maxima usada (muestreada cada 5 s).
 */
public final class EjecutarP {

	private EjecutarP() {
	}

	/**
	 * Retira de la poblacion a las personas de la lista: una por linea, y la primera linea es la cabecera. Devuelve
	 * cuantas ha retirado y cuantas de la lista no estaban.
	 */
	static int[] retirarPersonas(Population poblacion, Path lista) throws IOException {
		int retiradas = 0;
		int noEstan = 0;
		List<String> ids = Files.readAllLines(lista, StandardCharsets.UTF_8);
		for (String id : ids.subList(Math.min(1, ids.size()), ids.size())) {
			String limpio = id.strip();
			if (limpio.isEmpty()) {
				continue;
			}
			if (poblacion.removePerson(Id.createPersonId(limpio)) != null) {
				retiradas++;
			} else {
				noEstan++;
			}
		}
		return new int[]{retiradas, noEstan};
	}

	/**
	 * Con --tp-subir-cualquier-linea: transit.boardingAcceptance = checkStopOnly (TransitAgent lo lee de la configuracion
	 * al crear cada agente). Sin la opcion no toca la configuracion.
	 */
	static void subirCualquierLinea(Config config, boolean subirCualquiera) {
		if (subirCualquiera) {
			config.transit().setBoardingAcceptance(TransitConfigGroup.BoardingAcceptance.checkStopOnly);
		}
	}

	public static void main(String[] a) throws IOException {
		String salida = null;
		String penal = null;
		String vAP = null;
		String paradas = null;
		boolean guardia = true;
		boolean ultimo = false;
		Long semilla = null;
		double escala = 1.0;
		ModuloP.Opciones def = ModuloP.Opciones.porDefecto();
		double tope = def.topeAPieM();
		double topeAcceso = -1.0;
		boolean transP = def.transbordoPorP();
		double umbralTrans = def.umbralTransbordoS();
		boolean accP = def.accesoPorP();
		double umbralAcc = def.umbralAccesoS();
		double ampliacion = def.ampliacionAccesoS();
		boolean registrar = false;
		String listaRetirar = null;
		boolean subirCualquiera = false;
		for (int i = 1; i < a.length; i++) {
			switch (a[i]) {
				case "--salida" -> salida = a[++i];
				case "--penal" -> penal = a[++i];
				case "--sin-guardia" -> guardia = false;
				case "--ultimo-giro" -> ultimo = true;
				case "--semilla" -> semilla = Long.parseLong(a[++i]);
				case "--p-v-a-p" -> vAP = a[++i];
				case "--p-paradas" -> paradas = a[++i];
				case "--p-escala-tiempo" -> escala = Double.parseDouble(a[++i]);
				case "--p-tope-a-pie" -> {
					tope = Double.parseDouble(a[++i]);
					tope = tope <= 0 ? Double.MAX_VALUE : tope;
				}
				case "--p-tope-acceso" -> topeAcceso = Double.parseDouble(a[++i]);
				case "--p-transbordo" -> {
					String[] v = a[++i].split(":");
					transP = v[0].equals("P");
					umbralTrans = transP ? Double.parseDouble(v[1]) : 0.0;
				}
				case "--p-acceso" -> {
					String[] v = a[++i].split(":");
					accP = v[0].equals("P");
					umbralAcc = accP ? Double.parseDouble(v[1]) : 0.0;
					ampliacion = accP ? Double.parseDouble(v[2]) : 0.0;
				}
				case "--p-factor-andar" -> {
					String v = a[++i];
					RaptorPorP.FACTOR_ANDAR = v.equals("inf") ? Double.POSITIVE_INFINITY : Double.parseDouble(v);
				}
				case "--p-registro-decisiones" -> registrar = true;
				case "--p-sin-autobus-si-se-anda-mas" -> RaptorPorP.SIN_AUTOBUS_SI_SE_ANDA_MAS = true;
				case "--retirar-personas" -> listaRetirar = a[++i];
				case "--tp-subir-cualquier-linea" -> subirCualquiera = true;
				default -> throw new IllegalArgumentException(a[i]);
			}
		}
		if (salida == null || Files.exists(Path.of(salida))) {
			throw new IllegalStateException("Falta --salida o ya existe: " + salida);
		}
		if ((vAP == null) != (paradas == null)) {
			throw new IllegalStateException("--p-v-a-p y --p-paradas van juntas");
		}
		long t0 = System.currentTimeMillis();
		AtomicLong memMax = new AtomicLong();
		Thread muestreo = new Thread(() -> {
			Runtime rt = Runtime.getRuntime();
			while (!Thread.currentThread().isInterrupted()) {
				memMax.accumulateAndGet(rt.totalMemory() - rt.freeMemory(), Math::max);
				try {
					Thread.sleep(5000);
				} catch (InterruptedException e) {
					return;
				}
			}
		}, "memoria-P");
		muestreo.setDaemon(true);
		muestreo.start();

		Config config = ConfigUtils.loadConfig(a[0]);
		subirCualquierLinea(config, subirCualquiera);
		config.controller().setOutputDirectory(salida);
		config.controller().setOverwriteFileSetting(OutputDirectoryHierarchy.OverwriteFileSetting.failIfDirectoryExists);
		if (semilla != null) {
			config.global().setRandomSeed(semilla);
		}
		Scenario sc = ScenarioUtils.loadScenario(config);
		// personas que se retiran antes de empezar (una por linea; la primera linea es la cabecera): sirve para comparar
		// varias ejecuciones con las mismas personas
		int[] porLista = listaRetirar == null ? new int[2] : retirarPersonas(sc.getPopulation(), Path.of(listaRetirar));
		int retiradasPorLista = porLista[0];
		int deLaListaQueNoEstan = porLista[1];
		PenalizacionAcceso pen = penal == null ? PenalizacionAcceso.vacia() : PenalizacionAcceso.cargar(sc.getNetwork(), Path.of(penal));
		if (topeAcceso <= 0) {
			topeAcceso = tope;
		}
		ModuloP.Opciones op = new ModuloP.Opciones(escala, tope, transP, umbralTrans, accP, umbralAcc, ampliacion, topeAcceso);
		if (registrar) {
			RaptorPorP.DECISIONES = new java.util.concurrent.ConcurrentLinkedQueue<>();
		}
		ModuloP mp = vAP == null ? null : ModuloP.preparar(sc, Path.of(vAP), Path.of(paradas), op);
		long tPreparado = System.currentTimeMillis();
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
		if (mp != null) {
			c.addOverridingModule(mp);
		}
		GuardiaGirosQSim g = null;
		if (guardia) {
			g = new GuardiaGirosQSim(sc);
			GuardiaGirosQSim.instalar(c, sc, g);
		}
		c.run();
		muestreo.interrupt();
		StringBuilder j = new StringBuilder("{\"guardia\":" + guardia + ",\"ultimo_giro\":" + ultimo + ",\"semilla\":" + config.global().getRandomSeed());
		j.append(",\"router_consultas\":").append(RouterUltimoGiro.CONSULTAS.get()).append(",\"router_ilegales\":").append(RouterUltimoGiro.ILEGALES.get())
				.append(",\"router_corregidas\":").append(RouterUltimoGiro.CORREGIDAS.get()).append(",\"router_sin_ruta_legal\":").append(RouterUltimoGiro.SIN_RUTA_LEGAL.get());
		if (g != null) {
			j.append(",\"guardia_comprobaciones\":").append(g.comprobaciones).append(",\"guardia_abortos_modo\":").append(g.abortosModo)
					.append(",\"guardia_abortos_giro\":").append(g.abortosGiro).append(",\"guardia_olvidos_al_aparcar\":").append(g.olvidos);
			Files.write(Path.of(salida, "guardia_registro.tsv"), g.registro, StandardCharsets.UTF_8);
		}
		j.append(",\"personas_retiradas_por_lista\":").append(listaRetirar == null ? "null" : String.valueOf(retiradasPorLista)).append(",\"personas_de_la_lista_que_no_estan\":").append(deLaListaQueNoEstan);
		j.append(",\"tp_subida\":\"").append(config.transit().getBoardingAcceptance()).append("\"");
		j.append(",\"andar_por_P\":").append(mp != null);
		if (mp != null) {
			j.append(",\"p_escala_tiempo\":").append(escala).append(",\"p_tope_a_pie_m\":").append(tope == Double.MAX_VALUE ? "null" : String.valueOf(tope))
					.append(",\"p_tope_medido\":\"por el camino de P\",\"p_tope_acceso_m\":").append(topeAcceso == Double.MAX_VALUE ? "null" : String.valueOf(topeAcceso))
					.append(",\"p_transbordo\":\"").append(transP ? "P:" + umbralTrans : "recta").append("\",\"p_acceso\":\"").append(accP ? "P:" + umbralAcc + ":" + ampliacion : "recta")
					.append("\",\"p_factor_andar\":").append(Double.isInfinite(RaptorPorP.FACTOR_ANDAR) ? "\"inf\"" : String.valueOf(RaptorPorP.FACTOR_ANDAR))
					.append(",\"p_enlaces_restringidos\":").append(mp.grafo().enlacesRestringidos()).append(",\"p_enlaces_en_trozos\":").append(mp.grafo().enlacesEnTrozos())
					.append(",\"p_caminos_con_enlace_restringido\":").append(RutaPeatonalP.CON_ENLACE_RESTRINGIDO.get())
					.append(",\"p_tramos_inviables_devueltos\":").append(SinCaminoP.TRAMOS.get()).append(",\"p_personas_retiradas\":").append(mp.sinCamino.personasRetiradas.get()).append(",\"p_planes_inviables_descartados\":").append(mp.sinCamino.planesDescartados.get())
					.append(",\"tp_sin_tp_y_supera_el_tope\":").append(RaptorPorP.SIN_TP_Y_SUPERA_TOPE.get()).append(",\"tp_sin_tp_ni_camino_por_P\":").append(RaptorPorP.SIN_TP_NI_CAMINO.get())
					.append(",\"tp_con_tp_y_andar_por_encima_del_tope\":").append(RaptorPorP.CON_TP_Y_ANDAR_POR_ENCIMA_DEL_TOPE.get())
					.append(",\"tp_con_tp_y_andar_sobre_el_tope_solo_por_P\":").append(RaptorPorP.CON_TP_Y_ANDAR_SOBRE_EL_TOPE_SOLO_POR_P.get())
					.append(",\"tp_sin_tp_y_supera_el_tope_solo_por_P\":").append(RaptorPorP.SIN_TP_Y_SUPERA_TOPE_SOLO_POR_P.get())
					.append(",\"tp_sin_tp_por_falta_de_paradas\":").append(RaptorPorP.SIN_TP_POR_FALTA_DE_PARADAS.get())
					.append(",\"tp_tramos_a_pie_sobre_el_tope\":").append(RaptorPorP.TRAMOS_DE_TP_SOBRE_EL_TOPE.get())
					.append(",\"acceso_caminos_descartados_por_el_tope\":").append(BuscadorParadasP.DESCARTADAS_POR_EL_TOPE.get())
					.append(",\"acceso_busquedas\":").append(BuscadorParadasP.BUSQUEDAS.get()).append(",\"acceso_paradas_candidatas\":").append(BuscadorParadasP.PARADAS.get())
					.append(",\"acceso_ampliadas\":").append(BuscadorParadasP.AMPLIADAS.get()).append(",\"acceso_ampliadas_fuera_del_arbol\":").append(BuscadorParadasP.AMPLIADAS_FUERA_DEL_ARBOL.get())
					.append(",\"acceso_sin_paradas\":").append(BuscadorParadasP.SIN_PARADAS.get());
			java.util.List<String> reg = new java.util.ArrayList<>();
			reg.add(SinCaminoP.CABECERA);
			reg.addAll(mp.sinCamino.registro);
			Files.write(Path.of(salida, "sin_camino_P.tsv"), reg, StandardCharsets.UTF_8);
			if (RaptorPorP.DECISIONES != null) {
				java.util.List<String> dec = new java.util.ArrayList<>();
				dec.add(RaptorPorP.CABECERA_DECISIONES);
				dec.addAll(RaptorPorP.DECISIONES);
				Files.write(Path.of(salida, "decisiones_tp.tsv"), dec, StandardCharsets.UTF_8);
			}
			j.append(",\"p_nodos\":").append(mp.grafo().nodos()).append(",\"p_enlaces\":").append(mp.grafo().enlaces())
					.append(",\"p_enlaces_retirados_de_qsim\":").append(mp.retirados[0]).append(",\"p_nodos_retirados_de_qsim\":").append(mp.retirados[1])
					.append(",\"p_conectores\":").append(mp.conectores().contadores())
					.append(",\"p_transbordos\":").append(mp.resumenTransbordos)
					.append(",\"p_consultas\":").append(RutaPeatonalP.CONSULTAS.get()).append(",\"p_sin_camino\":").append(RutaPeatonalP.SIN_CAMINO.get())
					.append(",\"p_arboles\":").append(RutaPeatonalP.ARBOLES.get()).append(",\"p_mismo_enlace\":").append(RutaPeatonalP.MISMO_ENLACE.get())
					.append(",\"tp_viajes_enrutados\":").append(RaptorPorP.VIAJES.get()).append(",\"tp_con_transporte_publico\":").append(RaptorPorP.CON_TP.get())
					.append(",\"tp_a_pie_por_coste\":").append(RaptorPorP.A_PIE_POR_COSTE.get()).append(",\"tp_a_pie_sin_ruta_tp\":").append(RaptorPorP.A_PIE_SIN_TP.get())
					.append(",\"tp_transbordos_por_P\":").append(RaptorPorP.TRANSBORDOS.get()).append(",\"tp_transbordos_junto_al_acceso\":").append(RaptorPorP.TRANSBORDOS_JUNTO_AL_ACCESO.get()).append(",\"tp_tramos_de_0_m_en_la_misma_parada_quitados\":").append(RaptorPorP.MISMA_PARADA.get()).append(",\"tp_accesos_recalculados\":").append(RaptorPorP.ACCESOS_RECALCULADOS.get())
					.append(",\"tp_tramos_sin_ruta_P\":").append(RaptorPorP.TRAMOS_SIN_RUTA_P.get())
					.append(",\"tp_segundas_consultas\":").append(RaptorPorP.SEGUNDAS_CONSULTAS.get()).append(",\"tp_segundas_consultas_con_autobus\":").append(RaptorPorP.SEGUNDAS_CONSULTAS_CON_TP.get())
					.append(",\"p_sin_autobus_si_se_anda_mas\":").append(RaptorPorP.SIN_AUTOBUS_SI_SE_ANDA_MAS).append(",\"tp_a_pie_porque_se_anda_mas\":").append(RaptorPorP.A_PIE_PORQUE_SE_ANDA_MAS.get());
		}
		j.append(",\"segundos_preparacion\":").append((tPreparado - t0) / 1000).append(",\"segundos_total\":").append((System.currentTimeMillis() - t0) / 1000)
				.append(",\"memoria_max_usada_MB\":").append(memMax.get() / (1024 * 1024)).append(",\"memoria_max_jvm_MB\":").append(Runtime.getRuntime().maxMemory() / (1024 * 1024));
		j.append("}");
		Files.writeString(Path.of(salida, "recursos_ejecucion.json"), j.toString(), StandardCharsets.UTF_8);
		System.out.println(j);
	}
}
