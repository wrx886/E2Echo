package com.github.wrx886.e2echo.client.service;

import com.github.wrx886.e2echo.client.api.MessageApi;
import com.github.wrx886.e2echo.client.enums.ChannelEnum;
import com.github.wrx886.e2echo.client.enums.MessageTypeEnum;
import com.github.wrx886.e2echo.client.exception.E2EchoException;
import com.github.wrx886.e2echo.client.result.PageData;
import com.github.wrx886.e2echo.client.vo.broadcast.BroadcastMessageVo;
import com.github.wrx886.e2echo.client.vo.broadcast.BroadcastUserinfo;
import com.github.wrx886.e2echo.client.vo.req.MessageListReqVo;
import com.github.wrx886.e2echo.client.vo.resp.BroadcastMessageRespVo;
import com.github.wrx886.e2echo.client.vo.resp.BroadcastUserinfoRespVo;
import com.github.wrx886.e2echo.ecc.Ecc;
import com.github.wrx886.e2echo.ecc.EccMessage;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;

import static com.github.wrx886.e2echo.client.util.CommonUtil.currentOwner;


/**
 * 广播业务逻辑层。
 *
 * <p>广播只存服务端、不落本地库，所以这里都是直接和服务端打交道：读取按通道与类型查询，再用消息里
 * 的签名确认数据没有被篡改。广播分三种用途，都靠通道或 {@code to} 区分：用户资料（通道
 * {@code BROADCAST_USERINFO_NONE}）、帖子（{@code to = *}）、评论（{@code to = 帖子的消息 ID}）。</p>
 *
 * <p>订阅流也在这里：订阅关系存在本地库（见 {@code BroadcastSubscribe}），拉取时把当前用户订阅的
 * 作者当作 {@code from} 传给服务端过滤。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BroadcastService {

    /**
     * 帖子在 {@code to} 上的占位符。
     *
     * <p>帖子没有具体接收者，而服务端要求 {@code to} 非空，所以用 {@code *} 占位。发帖时调用方传空
     * 字符串，这里会换成它；拉帖子列表时调用方要自己传 {@code *}（列表查询按 {@code to} 区分帖子和
     * 评论，不再做空串转换，见 {@link #listMessage(MessageListReqVo)}）。</p>
     */
    private static final String POST_TO = "*";

    /**
     * 消息接口，用于读写服务端上的广播消息。
     */
    private final MessageApi messageApi;

    /**
     * JSON 对象映射器，用于广播正文的序列化与反序列化。
     */
    private final ObjectMapper objectMapper;

    /**
     * 订阅业务对象：拉取订阅流时要拿到当前用户订阅的作者。
     */
    private final BroadcastSubscribeService subscribeService;

    /**
     * 查询某个用户的资料：取该用户最新的一条用户资料广播。
     *
     * @param uid 用户公钥
     * @return 用户资料及消息信息（作者看签名过的 {@code from}），没有资料或签名校验不通过时返回
     * {@code null}
     */
    public BroadcastUserinfoRespVo userinfo(@NotBlank String uid) {
        // 不用按类型过滤：用户资料与广播消息分属不同通道，通道已经把它们分开了
        PageData<EccMessage> eccMessages = messageApi.list(new MessageListReqVo(
                List.of(uid),
                null,
                ChannelEnum.BROADCAST_USERINFO_NONE.name(),
                null,   // cursor：取最新一条，无需游标
                "DESC",
                1
        ));

        // 用户没有用户数据
        if (eccMessages.content().isEmpty()) {
            return null;
        }

        // 获取用户数据
        EccMessage eccMessage = eccMessages.content().get(0);

        // 验证签名
        if (!Ecc.verify(eccMessage)) {
            return null;
        }

        // 正式返回数据
        return new BroadcastUserinfoRespVo(
                eccMessage.getId(),
                eccMessage.getFrom(),
                eccMessage.getTo(),
                objectMapper.readValue(eccMessage.getMessage(), BroadcastUserinfo.class),
                eccMessage.getType(),
                eccMessage.getChannel(),
                eccMessage.getInfo()
        );
    }

    /**
     * 发布当前用户的资料：签名后作为一条广播消息发给服务端。
     *
     * <p>作者固定是当前登录用户（公钥写进 {@code from} 并参与签名），正文里不再带公钥。</p>
     *
     * @param userinfo 用户资料
     * @throws E2EchoException 签名失败，或发送失败
     */
    public void userinfo(@Valid BroadcastUserinfo userinfo) {
        EccMessage eccMessage = new EccMessage();
        eccMessage.setFrom(Ecc.getPublicKey());
        // 广播类消息没有具体接收者，但服务端要求 to 非空，这里统一用 * 占位（只起占位作用，没有实际
        // 含义：拉取按通道和类型过滤，不会拿 to 去匹配）
        eccMessage.setTo("*");
        eccMessage.setMessage(objectMapper.writeValueAsString(userinfo));
        eccMessage.setType(MessageTypeEnum.BROADCAST_USERINFO.name());
        eccMessage.setChannel(ChannelEnum.BROADCAST_USERINFO_NONE.name());
        eccMessage.setInfo("{}");
        try {
            eccMessage = Ecc.sign(eccMessage);
        } catch (Exception e) {
            throw new E2EchoException("消息签名失败！");
        }

        // 发送
        messageApi.save(eccMessage);
    }

    /**
     * 发布一条广播消息：帖子或评论。
     *
     * <p>{@code to} 为空时创建一级帖子；此时正文的 {@code replyToId} 是转发引用的一级帖子 ID。
     * {@code to} 非空时创建评论，正文的 {@code replyToId} 按现有语义表示被回复的评论。</p>
     *
     * @param messageVo 广播正文（文本 + 附件）
     * @param to        发布目标：空字符串是发帖，帖子的消息 ID 则是在该帖子下评论
     * @throws E2EchoException 签名失败，或发送失败
     */
    public void message(@Valid BroadcastMessageVo messageVo, @NotNull String to) {
        EccMessage eccMessage = new EccMessage();
        eccMessage.setFrom(Ecc.getPublicKey());
        // 传空就当发帖（用占位符）；否则把帖子 ID 填进 to，服务端据此知道这是该帖子下的评论
        eccMessage.setTo(StringUtils.hasText(to) ? to : POST_TO);
        eccMessage.setMessage(objectMapper.writeValueAsString(messageVo));
        eccMessage.setType(MessageTypeEnum.BROADCAST_MESSAGE.name());
        eccMessage.setChannel(ChannelEnum.BROADCAST_MESSAGE_NONE.name());
        eccMessage.setInfo("{}");
        try {
            eccMessage = Ecc.sign(eccMessage);
        } catch (Exception e) {
            throw new E2EchoException("消息签名失败！");
        }

        // 发送
        messageApi.save(eccMessage);
    }

    /**
     * 按消息 ID 查询一条广播消息（帖子或评论）。
     *
     * @param id 消息 ID
     * @return 广播消息，消息不存在或签名校验不通过时返回 {@code null}
     */
    public BroadcastMessageRespVo message(@NotBlank String id) {
        EccMessage eccMessage = messageApi.getById(id);
        // 验证消息 ID 与签名；空消息同样会被 Ecc.verify 判为无效
        if (!Ecc.verify(eccMessage)) {
            return null;
        }
        return new BroadcastMessageRespVo(
                eccMessage.getId(),
                eccMessage.getFrom(),
                eccMessage.getTo(),
                objectMapper.readValue(eccMessage.getMessage(), BroadcastMessageVo.class),
                eccMessage.getType(),
                eccMessage.getChannel(),
                eccMessage.getInfo()
        );
    }

    /**
     * 分页查询广播消息列表：{@code toList} 传 {@code *} 是帖子列表，传帖子 ID 是该帖子下的评论；
     * {@code fromList} 传作者公钥列表就只看这些人的帖子/评论，传空列表表示不按作者过滤。
     *
     * <p>每一条都会验签，验签失败（或正文解析失败）的那条在结果里占位为 {@code null}，这样前端还能
     * 按顺序展示其余消息，不会因为一条坏数据整页失败。</p>
     *
     * <p>请求体直接复用 {@link MessageListReqVo}，翻页用 {@code cursor} + {@code order}；{@code channel}
     * 由这里固定为广播消息通道，前端不用传；传了则必须是该值，否则拒绝，避免静默忽略不一致的通道。
     * 服务端始终返回第一页，翻页完全靠游标。</p>
     *
     * @param req 查询条件（作者、目标、游标、排序、分页）；目标含 {@code *} 时查帖子列表
     * @return 广播消息分页结果，坏数据对应 {@code null}
     * @throws E2EchoException 请求里带了与广播消息通道不一致的 {@code channel}
     */
    public PageData<BroadcastMessageRespVo> listMessage(MessageListReqVo req) {
        // 不用按类型过滤：帖子/评论与用户资料分属不同通道，通道已经把它们分开了
        // channel 固定为广播消息通道：不传就用固定值，传了必须一致，否则说明调用方搞错了通道
        if (StringUtils.hasText(req.channel()) && !ChannelEnum.BROADCAST_MESSAGE_NONE.name().equals(req.channel())) {
            throw new E2EchoException("广播消息列表的通道只能是 " + ChannelEnum.BROADCAST_MESSAGE_NONE.name() + "！");
        }

        PageData<EccMessage> eccMessages = messageApi.list(new MessageListReqVo(
                req.fromList(),
                req.toList(),
                ChannelEnum.BROADCAST_MESSAGE_NONE.name(),
                req.cursor(),
                req.order(),
                req.pageSize()
        ));

        // 消息转换：验签失败或正文解析失败的保留为 null，占住位置，前端按顺序展示其余消息
        List<BroadcastMessageRespVo> broadcastMessageRespVos = eccMessages.content().stream().map((eccMessage -> {
            try {
                // 校验签名
                if (!Ecc.verify(eccMessage)) {
                    return null;
                }
                return new BroadcastMessageRespVo(
                        eccMessage.getId(),
                        eccMessage.getFrom(),
                        eccMessage.getTo(),
                        objectMapper.readValue(eccMessage.getMessage(), BroadcastMessageVo.class),
                        eccMessage.getType(),
                        eccMessage.getChannel(),
                        eccMessage.getInfo()
                );
            } catch (Exception e) {
                log.error("广播消息处理失败！", e);
                return null;
            }
        })).toList();

        return new PageData<>(
                broadcastMessageRespVos,
                // 分页信息直接沿用服务端的：正文只是做了验签与解析，条数没变
                eccMessages.page()
        );
    }

    /**
     * 拉取订阅流：当前用户订阅的这些作者的帖子，外加自己的帖子，按消息 ID 倒序分页。
     *
     * <p>服务端不知道订阅关系，所以这里把订阅的作者列表当成 {@code fromList} 过滤条件传下去；
     * {@code toList} 固定传 {@code *}，只取帖子、不含评论。{@code cursor} 是倒序翻页的游标（只取 ID
     * 更小的）。</p>
     *
     * <p>列表里一定会带上自己：服务端把空的 {@code fromList} 当作"不过滤"，不带占位就会拉到所有人的
     * 帖子；拿自己当占位，订阅流默认也就包含了自己的帖子。</p>
     *
     * @param pageSize 每页条数
     * @param cursor   翻页游标，仅返回 ID 小于该值的消息，为空表示第一页
     * @return 广播帖子分页结果
     */
    public PageData<BroadcastMessageRespVo> listSubscribeMessage(int pageSize, String cursor) {
        List<String> subscribedPublicKey = new ArrayList<>(subscribeService.listSubscribedPublicKey());
        // 服务端把空的 fromList 当成不过滤（会拉到所有人），所以至少要放一个；这里放自己，订阅流默认也有自己的帖子
        subscribedPublicKey.add(currentOwner());
        return listMessage(new MessageListReqVo(
                subscribedPublicKey,
                List.of(POST_TO),
                null,       // channel 由 listMessage 固定为广播消息通道
                cursor,
                "DESC",
                pageSize
        ));
    }
}
