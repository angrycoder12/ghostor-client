package dev.lvstrng.argon.module;

/** Runtime state which must never survive a disconnect, world replacement, or dimension switch. */
public interface WorldStateResettable {
	void resetWorldState();
}
