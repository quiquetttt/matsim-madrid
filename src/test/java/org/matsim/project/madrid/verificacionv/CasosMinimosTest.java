package org.matsim.project.madrid.verificacionv;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Regresion de los casos minimos: fija tanto los mecanismos que funcionan como los limites conocidos de MATSim 2026.0.
 * Si un limite deja de fallar (por ejemplo, al cambiar de version), la prueba avisa para revisar la conclusion.
 */
class CasosMinimosTest {

	private static final List<String> DEBEN_SUPERAR = List.of("M01", "M02", "M03", "M04", "M05", "M06", "M07a", "M07b", "M08b", "M09", "M11b", "M11c", "M12b", "M12c", "M14", "M15a", "M15b", "M17a", "M17b", "M18", "M19", "M20", "M21");
	private static final List<String> LIMITES_CONOCIDOS = List.of("M04b", "M05a", "M08a", "M10", "M11a", "M12a", "M13", "M16");

	@Test
	void casosMinimos() throws IOException {
		// En target/ y no en @TempDir: en Windows el log de MATSim queda abierto y JUnit no podria borrar la carpeta.
		Path salida = Path.of("target", "verificacionv-minimos-" + System.currentTimeMillis());
		CasosMinimos.main(new String[]{salida.toString()});
		String json = Files.readString(salida.resolve("resultados_minimos.json"));
		for (String id : DEBEN_SUPERAR) {
			Assertions.assertTrue(superado(json, id), "Debe superar " + id);
		}
		for (String id : LIMITES_CONOCIDOS) {
			Assertions.assertFalse(superado(json, id), "Limite conocido que ya no falla, revisar: " + id);
		}
	}

	private static boolean superado(String json, String id) {
		Matcher m = Pattern.compile("\\{\"id\":\"" + Pattern.quote(id) + "\".*?\"superado\":(true|false)").matcher(json);
		Assertions.assertTrue(m.find(), "Falta " + id);
		return Boolean.parseBoolean(m.group(1));
	}
}
