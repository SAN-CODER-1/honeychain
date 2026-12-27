const fs = require("fs");
const path = require("path");
const { ethers } = require("hardhat");

const AMOY_CHAIN_ID = 80002n;

async function main() {
  const signers = await ethers.getSigners();
  const [deployer] = signers;
  if (!deployer) {
    throw new Error("No deployer account configured. Set POLYGON_SIGNER_PRIVATE_KEY.");
  }

  const network = await ethers.provider.getNetwork();
  if (network.chainId !== AMOY_CHAIN_ID) {
    throw new Error(`Expected Polygon Amoy (chainId 80002), got ${network.chainId}.`);
  }

  const anchorerAddress = (process.env.POLYGON_ANCHORER_ADDRESS || "").trim();
  if (anchorerAddress && !ethers.isAddress(anchorerAddress)) {
    throw new Error(`POLYGON_ANCHORER_ADDRESS is not a valid EVM address: ${anchorerAddress}`);
  }

  const factory = await ethers.getContractFactory("HoneyBatchRegistry");
  const registry = await factory.deploy();
  const deployTx = registry.deploymentTransaction();
  if (!deployTx) {
    throw new Error("Deployment transaction was not created.");
  }
  const receipt = await deployTx.wait();
  await registry.waitForDeployment();

  const contractAddress = await registry.getAddress();
  const deployerAddress = await deployer.getAddress();
  const effectiveAnchorer = anchorerAddress || deployerAddress;
  let anchorerAuthTxHash = null;

  if (anchorerAddress && anchorerAddress.toLowerCase() !== deployerAddress.toLowerCase()) {
    const authTx = await registry.setAnchorer(anchorerAddress, true);
    const authReceipt = await authTx.wait();
    anchorerAuthTxHash = authReceipt ? authReceipt.hash : authTx.hash;
    console.log(`Authorized anchorer ${anchorerAddress} (tx ${anchorerAuthTxHash}).`);
  }

  const record = {
    network: "Polygon Amoy Testnet",
    chainId: Number(network.chainId),
    contractAddress,
    deployer: deployerAddress,
    anchorer: effectiveAnchorer,
    anchorerAuthorizationTxHash: anchorerAuthTxHash,
    transactionHash: receipt ? receipt.hash : deployTx.hash,
    blockNumber: receipt ? receipt.blockNumber : null,
    deployedAt: new Date().toISOString(),
    explorer: `https://amoy.polygonscan.com/address/${contractAddress}`,
  };

  const outputDir = path.join(__dirname, "..", "deployments");
  fs.mkdirSync(outputDir, { recursive: true });
  const outputPath = path.join(outputDir, "amoy.json");
  fs.writeFileSync(outputPath, `${JSON.stringify(record, null, 2)}\n`, "utf8");

  console.log(`HoneyBatchRegistry deployed to: ${contractAddress}`);
  console.log(`Deployment tx: ${record.transactionHash} (block ${record.blockNumber})`);
  console.log(`Deployer/owner: ${deployerAddress}`);
  console.log(`Backend anchorer: ${effectiveAnchorer}`);
  console.log(`Deployment record written to: ${outputPath}`);
  console.log("Set POLYGON_CONTRACT_ADDRESS to this address and POLYGON_SIGNER_PRIVATE_KEY to the anchorer key on the backend (server-side only).");
  console.log(`Verify on https://amoy.polygonscan.com/address/${contractAddress}`);
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
