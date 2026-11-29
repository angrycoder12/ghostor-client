package dev.lvstrng.argon.event.events;

import com.mojang.logging.LogUtils;
import dev.lvstrng.argon.event.Event;
import dev.lvstrng.argon.event.Listener;
import java.util.ArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;

/** Fired after server block updates have been committed to the client level. */
public interface BlockUpdateListener extends Listener {
	void onBlockUpdate(BlockUpdateEvent event);

	final class BlockUpdateEvent extends Event<BlockUpdateListener> {
		private static final Logger LOGGER = LogUtils.getLogger();
		public final BlockPos pos;
		public final BlockState state;

		public BlockUpdateEvent(BlockPos pos, BlockState state) {
			this.pos = pos.immutable();
			this.state = state;
		}

		@Override
		public void fire(ArrayList<BlockUpdateListener> listeners) {
			for (BlockUpdateListener listener : listeners) {
				try {
					listener.onBlockUpdate(this);
				} catch (RuntimeException exception) {
					LOGGER.error("Ghostor block-update listener {} failed for {}; packet handling remains isolated",
							listener.getClass().getName(), pos, exception);
				}
			}
		}

		@Override
		public Class<BlockUpdateListener> getListenerType() {
			return BlockUpdateListener.class;
		}
	}
}
