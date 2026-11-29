package dev.lvstrng.argon.utils.action;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.function.Predicate;

/** Small, allocation-bounded priority arbiter shared by the coordinator. */
final class ActionArbiter<T> {
	private final IdentityHashMap<Object, Entry<T>> requests = new IdentityHashMap<>();
	private long sequence;

	void request(Object owner, String ownerKey, T value, int priority, long expiresAtTick) {
		Entry<T> previous = requests.get(owner);
		long stableSequence = previous == null ? sequence++ : previous.sequence();
		requests.put(owner, new Entry<>(owner, ownerKey, value, priority, expiresAtTick, stableSequence));
	}

	Entry<T> winner(long tick, Predicate<Object> ownerValid) {
		return winner(tick, ownerValid, ignored -> true);
	}

	Entry<T> winner(long tick, Predicate<Object> ownerValid, Predicate<Object> eligible) {
		purge(tick, ownerValid);
		Entry<T> best = null;
		for (Entry<T> candidate : requests.values()) {
			if (eligible.test(candidate.owner()) && (best == null || compare(candidate, best) < 0)) best = candidate;
		}
		return best;
	}

	List<Entry<T>> ordered(long tick, Predicate<Object> ownerValid) {
		purge(tick, ownerValid);
		ArrayList<Entry<T>> result = new ArrayList<>(requests.values());
		result.sort(this::compare);
		return result;
	}

	/** All resources requested by one owner form a single transaction for this tick. */
	static final class Claims {
		private final IdentityHashMap<Object, Claim> owners = new IdentityHashMap<>();

		void offer(Entry<?> entry, int channel, int dependencies) {
			Claim claim = owners.computeIfAbsent(entry.owner(), ignored -> new Claim(entry));
			claim.offered |= channel;
			claim.required |= channel | dependencies;
			claim.priority = Math.min(claim.priority, entry.priority());
		}

		void disallow(Object owner) {
			Claim claim = owners.get(owner);
			if (claim != null) claim.allowed = false;
		}

		void resolve(java.util.function.Consumer<Object> reject) {
			List<Claim> claims = new ArrayList<>(owners.values());
			claims.sort(java.util.Comparator.comparingInt((Claim c) -> c.priority).reversed()
					.thenComparing(c -> c.entry.ownerKey()));
			int taken = 0;
			for (Claim claim : claims) {
				if (!claim.allowed || claim.offered != claim.required || (taken & claim.required) != 0) {
					reject.accept(claim.entry.owner());
				} else {
					taken |= claim.required;
				}
			}
		}

		private static final class Claim {
			final Entry<?> entry;
			int priority;
			boolean allowed = true;
			int offered;
			int required;

			Claim(Entry<?> entry) {
				this.entry = entry;
				this.priority = entry.priority();
			}
		}
	}

	boolean has(Object owner) {
		return requests.containsKey(owner);
	}

	boolean isEmpty() {
		return requests.isEmpty();
	}

	void forEach(long tick, Predicate<Object> valid, java.util.function.Consumer<Entry<T>> consumer) {
		purge(tick, valid);
		requests.values().forEach(consumer);
	}

	void release(Object owner) {
		requests.remove(owner);
	}

	void clear() {
		requests.clear();
		sequence = 0L;
	}

	private void purge(long tick, Predicate<Object> ownerValid) {
		requests.entrySet().removeIf(entry -> entry.getValue().expiresAtTick() <= tick
				|| !ownerValid.test(entry.getKey()));
	}

	private int compare(Entry<T> first, Entry<T> second) {
		int priority = Integer.compare(second.priority(), first.priority());
		if (priority != 0) return priority;
		int owner = String.CASE_INSENSITIVE_ORDER.compare(first.ownerKey(), second.ownerKey());
		if (owner != 0) return owner;
		return Long.compare(first.sequence(), second.sequence());
	}

	record Entry<T>(Object owner, String ownerKey, T value, int priority,
			long expiresAtTick, long sequence) {}
}
