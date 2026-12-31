"""Print OpenCV input tensor references for SFaceTest without trained weights or photos."""

import hashlib

import cv2
import numpy as np
from onnx import TensorProto, helper


def recognizer():
    def image(name):
        return helper.make_tensor_value_info(name, TensorProto.FLOAT, [1, 3, 112, 112])

    graph = helper.make_graph(
        [helper.make_node("Identity", ["input"], ["output"])],
        "inspect_preprocessing", [image("input")], [image("output")],
    )
    model = helper.make_model(graph, opset_imports=[helper.make_opsetid("", 13)], ir_version=8)
    return cv2.FaceRecognizerSF.create("onnx", np.frombuffer(model.SerializeToString(), np.uint8), b"")


def main():
    reference = recognizer()
    rows, cols = np.indices((240, 240))
    blue = np.where(cols // 4 % 2 == 0, 220, 30)
    frame = np.stack([blue, rows % 64 * 4, cols % 64 * 4], axis=-1).astype(np.uint8)
    cases = [
        ("rotated", [91.8438, 109.1917, 144.797, 126.518, 108.4195, 148.1175, 76.3912, 171.8229, 120.2428, 186.1711]),
        ("left-edge", [37.7555, 69.7097, 77.3486, 60.6811, 62.7125, 87.8224, 51.5843, 114.6489, 84.3722, 107.1721]),
        ("bottom-right", [157.0934, 169.326, 202.2594, 172.3798, 177.932, 196.6649, 157.4508, 221.7385, 194.8536, 224.2674]),
    ]
    jitter = np.random.default_rng(100)
    for name, points in cases.copy():
        perturbed = (np.asarray(points) + jitter.uniform(-2, 2, 10)).astype(np.float32)
        cases.append((name + "-jitter", perturbed.tolist()))
    for name, points in cases:
        face = np.array([[0, 0, 240, 240, *points, 1]], dtype=np.float32)
        crop = reference.alignCrop(frame, face)
        tensor = reference.feature(crop)
        np.testing.assert_array_equal(tensor, crop[:, :, ::-1].transpose(2, 0, 1)[None])
        print(name, *points, hashlib.sha256(tensor.astype("<f4").tobytes()).hexdigest())


if __name__ == "__main__":
    main()
