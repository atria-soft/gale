package org.atriasoft.gale.window.pick;

import java.util.Map;

/**
 * A {@code Response} signal of a request, in plain Java values.
 * @param sender the unique name of the process that sent it
 * @param code the code: 0 the user picked, 1 the user cancelled, 2 anything else
 * @param results the results, the values being what the bus library gives: for {@code color}, three doubles (a list or an array)
 */
record PortalReply(String sender, long code, Map<String, Object> results) {
}
