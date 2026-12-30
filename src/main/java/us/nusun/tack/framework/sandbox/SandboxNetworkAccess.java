package us.nusun.tack.framework.sandbox;

import us.nusun.tack.framework.sandbox.grpc.policy.NetworkPolicyRule;

import java.util.List;

public interface SandboxNetworkAccess {
    List<NetworkPolicyRule> rules();

}
