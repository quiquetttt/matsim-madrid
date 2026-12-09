package org.matsim.project.madrid.peatonal;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Regresion de los casos minimos de la fase P en MATSim 2026.0: andar por P con el modulo propio (P1) y por la via
 * nativa (P2), acceso y salida del transporte publico por la acera correcta (P3a, P3b), transbordo por P (P4), viaje
 * entero a pie decidido con el tiempo por P (P5), acceso a pie al coche aparcado (P6), fusion del «transbordo» que
 * SwissRailRaptor intercala junto al acceso (P7a, y P7b sin fundir) y la guardia de giros, que olvida
 * el historial cuando el vehiculo aparca (G1a) y reproduce el aborto de T10 con el comportamiento anterior (G1b).
 * Y los casos de P v2 (CasosMinimosPv2): solo destino (S1-S4), sin tramo recto (N1), tope a pie medido por el camino de P (T1-T7), factor infinito (F1),
 * segunda consulta al Raptor cuando una parada es comun al origen y al destino (F2, F3),
 * esperas de los cruces (P8a, P8b), transbordos por P con radio 0 (P10a-c), acceso por P (P11a, P11b) y la comprobacion de
 * la configuracion (P12).
 */
class CasosMinimosPTest {

	private static final List<String> DEBEN_SUPERAR = List.of("P1", "P2", "P3a", "P3b", "P4", "P5", "P6", "P7a", "P7b", "G1a", "G1b",
			"S1", "S2", "S3", "S4", "N1", "T1", "T2", "T3", "T4", "T5", "T6", "T7", "F1", "F2", "F3", "F4", "F5", "R1", "P8a", "P8b", "P10a", "P10b", "P10c", "P11a", "P11b", "P12");

	@Test
	void casosMinimosP() throws IOException {
		// En target/ y no en @TempDir: en Windows el log de MATSim queda abierto y JUnit no podria borrar la carpeta.
		Path salida = Path.of("target", "peatonal-minimos-" + System.currentTimeMillis());
		CasosMinimosP.main(new String[]{salida.toString()});
		String json = Files.readString(salida.resolve("resultados_minimos_P.json"));
		for (String id : DEBEN_SUPERAR) {
			Matcher m = Pattern.compile("\\{\"id\":\"" + Pattern.quote(id) + "\".*?\"superado\":(true|false)").matcher(json);
			Assertions.assertTrue(m.find(), "Falta " + id);
			Assertions.assertTrue(Boolean.parseBoolean(m.group(1)), "Debe superar " + id);
		}
	}
}
