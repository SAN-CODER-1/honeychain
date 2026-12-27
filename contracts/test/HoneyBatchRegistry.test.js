const { expect } = require("chai");
const { ethers } = require("hardhat");

describe("HoneyBatchRegistry", function () {
  const batchCode = "HNY-2026-0001";
  const hashV1 = ethers.id("snapshot-v1");
  const hashV2 = ethers.id("snapshot-v2");

  async function deploy() {
    const [owner, anchorer, outsider] = await ethers.getSigners();
    const factory = await ethers.getContractFactory("HoneyBatchRegistry");
    const registry = await factory.deploy();
    await registry.waitForDeployment();
    return { registry, owner, anchorer, outsider };
  }

  it("allows the owner to anchor and verify a batch", async function () {
    const { registry } = await deploy();
    await expect(registry.anchorBatch(batchCode, hashV1, 1))
      .to.emit(registry, "BatchAnchored");

    expect(await registry.verifyBatch(batchCode, hashV1, 1)).to.equal(true);
    expect(await registry.verifyBatch(batchCode, hashV2, 1)).to.equal(false);
    expect(await registry.verifyBatch(batchCode, hashV1, 2)).to.equal(false);

    const anchor = await registry.getAnchor(batchCode);
    expect(anchor.dataHash).to.equal(hashV1);
    expect(anchor.version).to.equal(1n);
    expect(anchor.signer).to.equal(await registry.runner.getAddress());
  });

  it("rejects unauthorized anchorers", async function () {
    const { registry, outsider } = await deploy();
    await expect(registry.connect(outsider).anchorBatch(batchCode, hashV1, 1))
      .to.be.revertedWithCustomError(registry, "Unauthorized");
  });

  it("lets the owner authorize an anchorer", async function () {
    const { registry, anchorer } = await deploy();
    await registry.setAnchorer(anchorer.address, true);
    await expect(registry.connect(anchorer).anchorBatch(batchCode, hashV1, 1))
      .to.emit(registry, "BatchAnchored");
    await registry.setAnchorer(anchorer.address, false);
    await expect(registry.connect(anchorer).anchorBatch(batchCode, hashV2, 2))
      .to.be.revertedWithCustomError(registry, "Unauthorized");
  });

  it("requires strictly increasing versions", async function () {
    const { registry } = await deploy();
    await registry.anchorBatch(batchCode, hashV1, 2);
    await expect(registry.anchorBatch(batchCode, hashV1, 2))
      .to.be.revertedWithCustomError(registry, "StaleVersion");
    await expect(registry.anchorBatch(batchCode, hashV2, 1))
      .to.be.revertedWithCustomError(registry, "StaleVersion");
    await registry.anchorBatch(batchCode, hashV2, 3);
    expect(await registry.verifyBatch(batchCode, hashV2, 3)).to.equal(true);
    expect(await registry.verifyBatch(batchCode, hashV1, 2)).to.equal(false);
  });

  it("rejects anchoring the same hash as a newer version", async function () {
    const { registry } = await deploy();
    await registry.anchorBatch(batchCode, hashV1, 1);
    await expect(registry.anchorBatch(batchCode, hashV1, 2))
      .to.be.revertedWithCustomError(registry, "SameHashAlreadyAnchored");
  });

  it("rejects invalid inputs and zero-address ownership changes", async function () {
    const { registry } = await deploy();
    await expect(registry.anchorBatch("", hashV1, 1))
      .to.be.revertedWithCustomError(registry, "InvalidBatchCode");
    await expect(registry.anchorBatch(batchCode, ethers.ZeroHash, 1))
      .to.be.revertedWithCustomError(registry, "InvalidHash");
    await expect(registry.anchorBatch(batchCode, hashV1, 0))
      .to.be.revertedWithCustomError(registry, "InvalidVersion");
    await expect(registry.setAnchorer(ethers.ZeroAddress, true))
      .to.be.revertedWithCustomError(registry, "InvalidAddress");
    await expect(registry.transferOwnership(ethers.ZeroAddress))
      .to.be.revertedWithCustomError(registry, "InvalidAddress");
  });
});
