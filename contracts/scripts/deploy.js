const { ethers } = require("hardhat");

async function main() {
  const [deployer] = await ethers.getSigners();
  if (!deployer) {
    throw new Error("No deployer account configured. Set POLYGON_SIGNER_PRIVATE_KEY.");
  }
  const network = await ethers.provider.getNetwork();
  if (network.chainId !== 80002n) {
    throw new Error(`Expected Polygon Amoy (chainId 80002), got ${network.chainId}.`);
  }

  const factory = await ethers.getContractFactory("HoneyBatchRegistry");
  const registry = await factory.deploy();
  await registry.waitForDeployment();

  const address = await registry.getAddress();
  console.log(`HoneyBatchRegistry deployed to: ${address}`);
  console.log("Set POLYGON_CONTRACT_ADDRESS to this address on the backend.");
  console.log("Verify on https://amoy.polygonscan.com/address/" + address);
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
