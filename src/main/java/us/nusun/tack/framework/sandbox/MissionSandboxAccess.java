package us.nusun.tack.framework.sandbox;

import us.nusun.tack.framework.run.Mission;
import us.nusun.tack.framework.sandbox.grpc.NetworkPolicyRule;

import java.util.List;

public interface MissionSandboxAccess {
    List<NetworkPolicyRule> rules(Mission mission);

    default String executionSetup(Mission mission, String command) {
        return "";
    }
}
