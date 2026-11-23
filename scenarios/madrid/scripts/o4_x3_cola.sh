#!/usr/bin/env bash
# Copia para el repositorio de la cola que se uso de verdad en la ola 4 (06_Experimentos/V_matsim_final_20261121/scripts/o4_x3_cola.sh
# de la boveda, 21-11-2026; su registro es cola_registro.tsv). Cambios respecto del original, solo de rutas y de nombre de clase:
#   - las rutas absolutas de la boveda y de la carpeta local pasan a las variables MADRID_BOVEDA y MADRID_SALIDA (obligatorias);
#   - las clases salen del jar del repositorio (mvn package) y el lanzador es org.matsim.project.madrid.ultimogiro.Ejecutar (antes g6.Ejecutar);
#   - las configuraciones se leen de scenarios/madrid/configs y los registros van a MADRID_SALIDA/logs (nunca al repositorio ni a la boveda).
#
# Ola 4, ejecucion final: cola de ejecuciones de MATSim 2026.0 con el router del ultimo giro y la guardia, de una en una.
# Se puede retomar tras una suspension o un corte:
#   - una ejecucion TERMINADA (tiene recursos_ejecucion.json) no se repite: se salta;
#   - una ejecucion a medias (carpeta sin recursos_ejecucion.json) se aparta con el sufijo _incompleta_HHMMSS y se vuelve a lanzar;
#   - con REPETIR=1 una ejecucion terminada se aparta con el sufijo _antes_HHMMSS y se vuelve a lanzar. Nunca se borra ni se sobrescribe nada.
# Antes de cada ejecucion comprueba que existe la prueba de ComprobarConsistencia de su red (o4_a4_redes.sh) y que marca todo consistente.
# Uso (Git Bash): MADRID_BOVEDA=... MADRID_SALIDA=... o4_x3_cola.sh LISTA
#   LISTA = archivo con una ejecucion por linea: NOMBRE CONFIG SEMILLA XMX [opciones del lanzador]; las rutas de --penal son relativas a MADRID_BOVEDA.
set -u
: "${MADRID_BOVEDA:?falta MADRID_BOVEDA (raiz de la boveda con 03_Datos)}"
: "${MADRID_SALIDA:?falta MADRID_SALIDA (carpeta local para las salidas, fuera del repositorio)}"
LISTA=$(cd "$(dirname "$1")" && pwd)/$(basename "$1")
REPO=$(cd "$(dirname "$0")/../../.." && pwd)
CFG=$REPO/scenarios/madrid/configs
cd "$MADRID_BOVEDA" || exit 1
R=03_Datos/analisis/mapa_gis_madrid/resultados/2026-11-21_V_v5_2
L=$MADRID_SALIDA
CP="$(cygpath -w "$REPO/matsim-example-project-0.0.1-SNAPSHOT.jar")"
mkdir -p "$L/ejecuciones" "$L/logs"
for p in $R/pruebas/p3_consistencia_v52_base.json $R/pruebas/p3_consistencia_v52_escenario_VAO.json; do
  grep -q '"todos_consistentes": true' $p || { echo "ComprobarConsistencia no limpia: $p"; exit 1; }
done
while read -r n cfg sem xmx resto; do
  [ -z "${n:-}" ] && continue
  case $n in \#*) continue;; esac
  d=$L/ejecuciones/$n
  if [ -e "$d/recursos_ejecucion.json" ] && [ "${REPETIR:-0}" != 1 ]; then echo "== $n ya terminada: se salta"; continue; fi
  if [ -e "$d" ]; then
    if [ -e "$d/recursos_ejecucion.json" ]; then mv "$d" "${d}_antes_$(date +%H%M%S)"; else mv "$d" "${d}_incompleta_$(date +%H%M%S)"; fi
  fi
  ini=$(date +%s)
  echo "== $(date +%H:%M:%S) $n"
  # shellcheck disable=SC2086
  java -Xmx$xmx -cp "$CP" org.matsim.project.madrid.ultimogiro.Ejecutar "$(cygpath -w "$CFG/$cfg")" --salida "$(cygpath -w "$d")" --semilla $sem $resto > "$L/logs/ej_$n.log" 2>&1
  cod=$?
  fin=$(date +%s)
  echo -e "$n\t$cfg\t$sem\t$xmx\t$resto\t$(date -d @$ini +%Y-%m-%dT%H:%M:%S)\t$(date -d @$fin +%Y-%m-%dT%H:%M:%S)\t$((fin - ini))\t$cod\t$(tail -1 "$L/logs/ej_$n.log" | cut -c1-400)" >> "$L/cola_registro.tsv"
  echo "$n: codigo $cod, $((fin - ini)) s: $(tail -1 "$L/logs/ej_$n.log" | cut -c1-300)"
done < "$LISTA"
echo COLA_TERMINADA
