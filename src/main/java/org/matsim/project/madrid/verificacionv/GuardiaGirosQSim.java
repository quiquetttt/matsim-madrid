package org.matsim.project.madrid.verificacionv;

import com.google.inject.Inject;
import com.google.inject.Provider;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.network.Link;
import org.matsim.core.api.experimental.events.EventsManager;
import org.matsim.core.controler.Controler;
import org.matsim.core.mobsim.qsim.AbstractQSimModule;
import org.matsim.core.mobsim.qsim.qnetsimengine.ConfigurableQNetworkFactory;
import org.matsim.core.mobsim.qsim.qnetsimengine.DefaultTurnAcceptanceLogic;
import org.matsim.core.mobsim.qsim.qnetsimengine.QLaneI;
import org.matsim.core.mobsim.qsim.qnetsimengine.QLinkI;
import org.matsim.core.mobsim.qsim.qnetsimengine.QNetwork;
import org.matsim.core.mobsim.qsim.qnetsimengine.QNetworkFactory;
import org.matsim.core.mobsim.qsim.qnetsimengine.QVehicle;
import org.matsim.core.mobsim.qsim.qnetsimengine.TurnAcceptanceLogic;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.network.turnRestrictions.DisallowedNextLinks;
import org.matsim.vehicles.Vehicle;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Guardia experimental en QSim. MATSim 2026.0 comprueba en {@code DefaultTurnAcceptanceLogic} solo que el enlace exista
 * y sea contiguo (la comprobacion de modo esta comentada, "MATSIM-533") y ninguna clase de mobsim/qsim consulta
 * DisallowedNextLinks. Esta guardia hace que una ruta precalculada ilegal aborte al vehiculo y lo registre.
 *
 * No es un modelo de comportamiento: sirve para que la simulacion falle de forma visible y separar la prueba del
 * router de la prueba de la simulacion. El modo se toma del tipo de vehiculo (networkMode), no del agente.
 */
public final class GuardiaGirosQSim implements TurnAcceptanceLogic {

	private final DefaultTurnAcceptanceLogic base = new DefaultTurnAcceptanceLogic();
	private final Map<Id<Vehicle>, Deque<Id<Link>>> historia = new ConcurrentHashMap<>();
	private final int profundidad;
	public final AtomicLong comprobaciones = new AtomicLong();
	public final AtomicLong abortosModo = new AtomicLong();
	public final AtomicLong abortosGiro = new AtomicLong();
	public final List<String> registro = Collections.synchronizedList(new ArrayList<>());
	/** enlace inicial -> modo -> secuencias completas (sin el enlace inicial). Solo lectura durante la simulacion. */
	private final Map<Id<Link>, Map<String, List<List<Id<Link>>>>> prohibidas = new HashMap<>();

	public GuardiaGirosQSim(Scenario scenario) {
		int max = 1;
		for (Link l : scenario.getNetwork().getLinks().values()) {
			DisallowedNextLinks d = NetworkUtils.getDisallowedNextLinks(l);
			if (d != null) {
				prohibidas.put(l.getId(), d.getAsMap());
				for (List<List<Id<Link>>> v : d.getAsMap().values()) {
					for (List<Id<Link>> s : v) {
						max = Math.max(max, s.size());
					}
				}
			}
		}
		this.profundidad = max + 1;
	}

	@Override
	public AcceptTurn isAcceptingTurn(Link actual, QLaneI carril, Id<Link> siguiente, QVehicle veh, QNetwork red, double now) {
		AcceptTurn t = base.isAcceptingTurn(actual, carril, siguiente, veh, red, now);
		if (t != AcceptTurn.GO) {
			return t;
		}
		comprobaciones.incrementAndGet();
		String modo = veh.getVehicle().getType().getNetworkMode();
		QLinkI q = red.getNetsimLinks().get(siguiente);
		if (!q.getLink().getAllowedModes().contains(modo)) {
			abortosModo.incrementAndGet();
			if (registro.size() < 1000) {
				registro.add(now + "\tmodo\t" + veh.getId() + "\t" + modo + "\t" + actual.getId() + "->" + siguiente);
			}
			return AcceptTurn.ABORT;
		}
		Deque<Id<Link>> h = historia.computeIfAbsent(veh.getId(), x -> new ArrayDeque<>());
		if (h.isEmpty() || !h.peekLast().equals(actual.getId())) {
			h.addLast(actual.getId());
			while (h.size() > profundidad) {
				h.removeFirst();
			}
		}
		if (violaSecuencia(h, siguiente, modo)) {
			abortosGiro.incrementAndGet();
			if (registro.size() < 1000) {
				registro.add(now + "\tgiro\t" + veh.getId() + "\t" + modo + "\t" + actual.getId() + "->" + siguiente);
			}
			return AcceptTurn.ABORT;
		}
		return AcceptTurn.GO;
	}

	private boolean violaSecuencia(Deque<Id<Link>> h, Id<Link> siguiente, String modo) {
		List<Id<Link>> recorrido = new ArrayList<>(h);
		recorrido.add(siguiente);
		int n = recorrido.size();
		for (int i = 0; i < n - 1; i++) {
			Map<String, List<List<Id<Link>>>> m = prohibidas.get(recorrido.get(i));
			if (m == null) {
				continue;
			}
			List<List<Id<Link>>> seqs = m.get(modo);
			if (seqs == null) {
				continue;
			}
			for (List<Id<Link>> s : seqs) {
				if (i + 1 + s.size() != n) {
					continue;
				}
				boolean igual = true;
				Iterator<Id<Link>> it = s.iterator();
				for (int j = i + 1; j < n; j++) {
					if (!recorrido.get(j).equals(it.next())) {
						igual = false;
						break;
					}
				}
				if (igual) {
					return true;
				}
			}
		}
		return false;
	}

	/** Instala la guardia sustituyendo la fabrica de red de QSim. */
	public static void instalar(Controler controler, Scenario scenario, GuardiaGirosQSim guardia) {
		controler.addOverridingQSimModule(new AbstractQSimModule() {
			@Override
			protected void configureQSim() {
				bind(QNetworkFactory.class).toProvider(new Provider<>() {
					@Inject
					private EventsManager events;

					@Override
					public QNetworkFactory get() {
						ConfigurableQNetworkFactory f = new ConfigurableQNetworkFactory(events, scenario);
						f.setTurnAcceptanceLogic(guardia);
						return f;
					}
				});
			}
		});
	}
}
