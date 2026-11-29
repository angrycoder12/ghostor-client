package dev.lvstrng.argon.event.events;

import com.mojang.logging.LogUtils;
import dev.lvstrng.argon.event.Event;
import dev.lvstrng.argon.event.Listener;
import java.util.ArrayList;
import net.minecraft.world.level.chunk.LevelChunk;
import org.slf4j.Logger;

/** Fired on the client thread after a complete chunk packet has been applied. */
public interface ChunkDataListener extends Listener {
	void onChunkData(ChunkDataEvent event);

	final class ChunkDataEvent extends Event<ChunkDataListener> {
		private static final Logger LOGGER = LogUtils.getLogger();
		public final LevelChunk chunk;

		public ChunkDataEvent(LevelChunk chunk) {
			this.chunk = chunk;
		}

		@Override
		public void fire(ArrayList<ChunkDataListener> listeners) {
			for (ChunkDataListener listener : listeners) {
				try {
					listener.onChunkData(this);
				} catch (RuntimeException exception) {
					LOGGER.error("Ghostor chunk listener {} failed for {}; packet handling remains isolated",
							listener.getClass().getName(), chunk.getPos(), exception);
				}
			}
		}

		@Override
		public Class<ChunkDataListener> getListenerType() {
			return ChunkDataListener.class;
		}
	}
}
