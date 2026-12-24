/*
 * Copyright (c) 2026 Lazy AE2 UD contributors
 *
 * MIT with the "Good, not Evil" clause; see LICENSE.md.
 */

package lazyae2.util;

import appeng.api.networking.IGridNode;
import appeng.me.helpers.AENetworkProxy;

public final class NodeState {

    private NodeState() {
    }

    /**
     * Whether the machine has power and a channel. Not {@code isActive()}, which also says no while the network is
     * finding its channels anew: a pattern list taken in those ticks would come out empty, and with the machine's
     * channel unchanged nothing would ask for it again.
     */
    public static boolean isPoweredWithChannel(final AENetworkProxy proxy) {
        final IGridNode node = proxy.getNode();
        return node != null && node.meetsChannelRequirements() && proxy.isPowered();
    }
}
