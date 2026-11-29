package dev.lvstrng.argon.event;

import dev.lvstrng.argon.Argon;


import java.util.ArrayList;
import java.util.concurrent.ConcurrentHashMap;


public final class EventManager {
	private final ConcurrentHashMap<Class<? extends Listener>, ArrayList<PrioritizedListener<? extends Listener>>> listenerMap;
	private final ConcurrentHashMap<Class<? extends Listener>, ArrayList<? extends Listener>> dispatchCache;

	public EventManager() {
		listenerMap = new ConcurrentHashMap<>();
		dispatchCache = new ConcurrentHashMap<>();
	}

	public static <L extends Listener, E extends Event<L>> void fire(E event) {
		EventManager eventManager = Argon.INSTANCE.getEventManager();
		if (eventManager != null) {
			eventManager.fireImpl(event);
		}
	}

	private <L extends Listener, E extends Event<L>> void fireImpl(E event) {
		Class<L> listenerType = event.getListenerType();
		ArrayList<L> snapshot = (ArrayList<L>) dispatchCache.get(listenerType);
		if (snapshot != null && !snapshot.isEmpty()) event.fire(snapshot);
	}

	public <L extends Listener> void add(Class<L> type, L listener) {
		add(type, listener, 0);
	}

	public synchronized <L extends Listener> void add(Class<L> type, L listener, int priority) {
		ArrayList<PrioritizedListener<L>> listeners = (ArrayList<PrioritizedListener<L>>) (Object) listenerMap.get(type);
		if (listeners == null) {
			listeners = new ArrayList<>();
			listenerMap.put(type, (ArrayList<PrioritizedListener<? extends Listener>>) (Object) listeners);
		}
		for (PrioritizedListener<L> entry : listeners)
			if (entry.getListener() == listener) return;
		listeners.add(new PrioritizedListener<>(listener, priority));
		rebuild(type, listeners);
	}

	public synchronized <L extends Listener> void remove(Class<L> type, L listener) {
		ArrayList<PrioritizedListener<L>> listeners = (ArrayList<PrioritizedListener<L>>) (Object) listenerMap.get(type);
		if (listeners != null) {
			listeners.removeIf(l -> l.getListener().equals(listener));
			rebuild(type, listeners);
		}
	}

	private <L extends Listener> void rebuild(Class<L> type, ArrayList<PrioritizedListener<L>> listeners) {
		ArrayList<PrioritizedListener<L>> ordered = new ArrayList<>(listeners);
		ordered.sort((a, b) -> Integer.compare(b.getPriority(), a.getPriority()));
		ArrayList<L> snapshot = new ArrayList<>(ordered.size());
		for (PrioritizedListener<L> entry : ordered) {
			if (entry != null && entry.getListener() != null) snapshot.add(entry.getListener());
		}
		dispatchCache.put(type, snapshot);
	}

	
	private static class PrioritizedListener<L extends Listener> {
		private final L listener;
		private final int priority;

		public PrioritizedListener(L listener) {
			this(listener, 0);
		}

		public PrioritizedListener(L listener, int priority) {
			this.listener = listener;
			this.priority = priority;
		}

		public int getPriority() {
			return priority;
		}

		public L getListener() {
			return listener;
		}
	}
}
