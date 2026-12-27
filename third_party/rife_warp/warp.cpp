// rife implemented with ncnn library

#include "rife_ops.h"

#include "warp.comp.hex.h"
#include "warp_pack4.comp.hex.h"

using namespace ncnn;

Warp::Warp()
{
    support_vulkan = true;

    pipeline_warp = 0;
    pipeline_warp_pack4 = 0;
    pipeline_warp_pack8 = 0;
}

int Warp::create_pipeline(const Option& opt)
{
    if (!vkdev)
        return 0;

    std::vector<vk_specialization_type> specializations(0 + 0);

    {
        static std::vector<uint32_t> spirv;
        static ncnn::Mutex lock;
        {
            ncnn::MutexLockGuard guard(lock);
            if (spirv.empty() && compile_spirv_module(warp_comp_data, sizeof(warp_comp_data), opt, spirv) != 0)
                spirv.clear();
            if (spirv.empty())
                return -1;
        }

        pipeline_warp = new Pipeline(vkdev);
        pipeline_warp->set_optimal_local_size_xyz();
        if (pipeline_warp->create(spirv.data(), spirv.size() * 4, specializations) != 0)
            return -1;
    }

    {
        static std::vector<uint32_t> spirv;
        static ncnn::Mutex lock;
        {
            ncnn::MutexLockGuard guard(lock);
            if (spirv.empty() && compile_spirv_module(warp_pack4_comp_data, sizeof(warp_pack4_comp_data), opt, spirv) != 0)
                spirv.clear();
            if (spirv.empty())
                return -1;
        }

        pipeline_warp_pack4 = new Pipeline(vkdev);
        pipeline_warp_pack4->set_optimal_local_size_xyz();
        if (pipeline_warp_pack4->create(spirv.data(), spirv.size() * 4, specializations) != 0)
            return -1;
    }

    return 0;
}

int Warp::destroy_pipeline(const Option& opt)
{
    delete pipeline_warp;
    pipeline_warp = 0;

    delete pipeline_warp_pack4;
    pipeline_warp_pack4 = 0;

    delete pipeline_warp_pack8;
    pipeline_warp_pack8 = 0;

    return 0;
}

int Warp::forward(const std::vector<Mat>& bottom_blobs, std::vector<Mat>& top_blobs, const Option& opt) const
{
    const Mat& image_blob = bottom_blobs[0];
    const Mat& flow_blob = bottom_blobs[1];

    const int w = image_blob.w;
    const int h = image_blob.h;
    const int channels = image_blob.c;

    Mat& top_blob = top_blobs[0];
    top_blob.create(w, h, channels);
    if (top_blob.empty())
        return -100;

    const Mat flow_x = flow_blob.channel(0);
    const Mat flow_y = flow_blob.channel(1);

    #pragma omp parallel for num_threads(opt.num_threads)
    for (int y = 0; y < h; y++)
    {
        const int block = 64;
        int at[4][block];
        float alpha[block];
        float beta[block];

        for (int from = 0; from < w; from += block)
        {
            const int n = std::min(block, w - from);
            const float* fxptr = flow_x.row(y) + from;
            const float* fyptr = flow_y.row(y) + from;

            for (int i = 0; i < n; i++)
            {
                float sample_x = (from + i) + fxptr[i];
                float sample_y = y + fyptr[i];

                int x0 = floorf(std::min(std::max(-1.f, sample_x), (float)w));
                int y0 = floorf(std::min(std::max(-1.f, sample_y), (float)h));
                int x1 = x0 + 1;
                int y1 = y0 + 1;

                x0 = std::min(std::max(x0, 0), w - 1);
                y0 = std::min(std::max(y0, 0), h - 1);
                x1 = std::min(std::max(x1, 0), w - 1);
                y1 = std::min(std::max(y1, 0), h - 1);

                alpha[i] = sample_x - x0;
                beta[i] = sample_y - y0;
                at[0][i] = y0 * w + x0;
                at[1][i] = y0 * w + x1;
                at[2][i] = y1 * w + x0;
                at[3][i] = y1 * w + x1;
            }

            for (int q = 0; q < channels; q++)
            {
                const float* image = image_blob.channel(q);
                float* outptr = top_blob.channel(q).row(y) + from;

                for (int i = 0; i < n; i++)
                {
                    float v4 = image[at[0][i]] * (1 - alpha[i]) + image[at[1][i]] * alpha[i];
                    float v5 = image[at[2][i]] * (1 - alpha[i]) + image[at[3][i]] * alpha[i];

                    outptr[i] = v4 * (1 - beta[i]) + v5 * beta[i];
                }
            }
        }
    }

    return 0;
}

int Warp::forward(const std::vector<VkMat>& bottom_blobs, std::vector<VkMat>& top_blobs, VkCompute& cmd, const Option& opt) const
{
    const VkMat& image_blob = bottom_blobs[0];
    const VkMat& flow_blob = bottom_blobs[1];

    int w = image_blob.w;
    int h = image_blob.h;
    int channels = image_blob.c;
    size_t elemsize = image_blob.elemsize;
    int elempack = image_blob.elempack;

    VkMat& top_blob = top_blobs[0];
    top_blob.create(w, h, channels, elemsize, elempack, opt.blob_vkallocator);
    if (top_blob.empty())
        return -100;

    std::vector<VkMat> bindings(3);
    bindings[0] = image_blob;
    bindings[1] = flow_blob;
    bindings[2] = top_blob;

    std::vector<vk_constant_type> constants(4);
    constants[0].i = top_blob.w;
    constants[1].i = top_blob.h;
    constants[2].i = top_blob.c;
    constants[3].i = top_blob.cstep;

    if (elempack != 1 && elempack != 4)
        return -1;

    if (elempack == 4)
    {
        cmd.record_pipeline(pipeline_warp_pack4, bindings, constants, top_blob);
    }
    else // if (elempack == 1)
    {
        cmd.record_pipeline(pipeline_warp, bindings, constants, top_blob);
    }

    return 0;
}
