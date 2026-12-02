package app.cairn.web.internal;

import java.net.InetAddress;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.web.server.autoconfigure.ServerProperties;

/**
 * Warns once at startup when the server may be reachable from other machines (TM-07). The default
 * is 127.0.0.1; the container sets 0.0.0.0 on purpose and Compose publishes the port on loopback
 * only. The message names the setting, never the address or the network.
 */
final class BindAddressCheck implements SmartInitializingSingleton {

  private static final Logger log = LoggerFactory.getLogger(BindAddressCheck.class);

  private final ServerProperties properties;

  BindAddressCheck(ServerProperties properties) {
    this.properties = properties;
  }

  @Override
  public void afterSingletonsInstantiated() {
    InetAddress address = properties.getAddress();
    // No address at all means the server listens on every interface.
    if (address == null || !address.isLoopbackAddress()) {
      log.warn(
          "server.address is not a loopback address, so other machines may reach Cairn;"
              + " set server.address to 127.0.0.1 unless that is intended");
    }
  }
}
