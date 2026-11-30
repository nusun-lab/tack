package us.nusun.tack.framework.sandbox;

import us.nusun.tack.framework.run.Mission;
import us.nusun.tack.framework.sandbox.grpc.policy.NetworkPolicyRule;

import java.util.List;

public interface MissionSandboxAccess {
    List<NetworkPolicyRule> rules(Mission mission);

}
