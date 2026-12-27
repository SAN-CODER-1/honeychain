// SPDX-License-Identifier: MIT
pragma solidity ^0.8.24;

/**
 * @title HoneyBatchRegistry
 * @notice Stores immutable SHA-256 batch snapshot fingerprints on Polygon Amoy.
 *         Only hashes, snapshot versions, timestamps, and the signing account are
 *         stored on-chain. Raw telemetry, images, and personal data stay off-chain.
 */
contract HoneyBatchRegistry {
    struct Anchor {
        bytes32 dataHash;
        uint64 version;
        uint64 anchoredAt;
        address signer;
    }

    address public owner;
    mapping(address => bool) public anchorers;
    mapping(string => Anchor) private _anchors;

    event BatchAnchored(
        string indexed batchCode,
        bytes32 indexed dataHash,
        uint64 version,
        address indexed signer,
        uint64 anchoredAt
    );
    event AnchorerUpdated(address indexed account, bool allowed);
    event OwnershipTransferred(address indexed previousOwner, address indexed newOwner);

    error Unauthorized();
    error InvalidAddress();
    error InvalidBatchCode();
    error InvalidHash();
    error InvalidVersion();
    error StaleVersion(uint64 currentVersion, uint64 newVersion);
    error SameHashAlreadyAnchored();

    modifier onlyOwner() {
        if (msg.sender != owner) revert Unauthorized();
        _;
    }

    modifier onlyAnchorer() {
        if (msg.sender != owner && !anchorers[msg.sender]) revert Unauthorized();
        _;
    }

    constructor() {
        owner = msg.sender;
        emit OwnershipTransferred(address(0), msg.sender);
    }

    function setAnchorer(address account, bool allowed) external onlyOwner {
        if (account == address(0)) revert InvalidAddress();
        anchorers[account] = allowed;
        emit AnchorerUpdated(account, allowed);
    }

    function transferOwnership(address newOwner) external onlyOwner {
        if (newOwner == address(0)) revert InvalidAddress();
        emit OwnershipTransferred(owner, newOwner);
        owner = newOwner;
    }

    /**
     * @notice Anchors a newer snapshot version for a batch code.
     * @dev Versions must strictly increase so a delayed old transaction cannot
     *      overwrite a newer anchor. Re-anchoring changed data creates a new version.
     */
    function anchorBatch(string calldata batchCode, bytes32 dataHash, uint64 version) external onlyAnchorer {
        if (bytes(batchCode).length == 0) revert InvalidBatchCode();
        if (dataHash == bytes32(0)) revert InvalidHash();
        if (version == 0) revert InvalidVersion();

        Anchor storage existing = _anchors[batchCode];
        if (version <= existing.version) revert StaleVersion(existing.version, version);
        if (existing.version != 0 && existing.dataHash == dataHash) revert SameHashAlreadyAnchored();

        uint64 timestamp = uint64(block.timestamp);
        _anchors[batchCode] = Anchor({
            dataHash: dataHash,
            version: version,
            anchoredAt: timestamp,
            signer: msg.sender
        });

        emit BatchAnchored(batchCode, dataHash, version, msg.sender, timestamp);
    }

    function getAnchor(string calldata batchCode)
        external
        view
        returns (bytes32 dataHash, uint64 version, uint64 anchoredAt, address signer)
    {
        Anchor storage anchor = _anchors[batchCode];
        return (anchor.dataHash, anchor.version, anchor.anchoredAt, anchor.signer);
    }

    function verifyBatch(string calldata batchCode, bytes32 dataHash, uint64 version)
        external
        view
        returns (bool)
    {
        Anchor storage anchor = _anchors[batchCode];
        return anchor.version != 0 && anchor.version == version && anchor.dataHash == dataHash;
    }
}
