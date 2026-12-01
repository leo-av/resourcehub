package app.resourcehub.platform.business.structs;

public enum ProvisioningStepCode {
    REGISTER((short) 1),
    CREATE_DATABASE((short) 2),
    MIGRATE((short) 3),
    SEED((short) 4),
    CREATE_ADMIN((short) 5),
    ACTIVATE((short) 6);

    private final short order;

    ProvisioningStepCode(short order) {
        this.order = order;
    }

    public short order() {
        return order;
    }
}
