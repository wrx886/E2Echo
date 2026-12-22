package com.github.wrx886.e2echo.client.controller;

import com.github.wrx886.e2echo.client.result.PageData;
import com.github.wrx886.e2echo.client.result.Result;
import com.github.wrx886.e2echo.client.service.BroadcastService;
import com.github.wrx886.e2echo.client.vo.broadcast.BroadcastUserinfo;
import com.github.wrx886.e2echo.client.vo.req.BroadcastMessageReq;
import com.github.wrx886.e2echo.client.vo.req.MessageListReqVo;
import com.github.wrx886.e2echo.client.vo.resp.BroadcastMessageRespVo;
import com.github.wrx886.e2echo.client.vo.resp.BroadcastUserinfoRespVo;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/**
 * 广播接口。
 *
 * <p>客户端自己的 HTTP 接口：读取或发布广播类的数据——用户资料、帖子与评论。广播只存服务端、不落
 * 本地库，所以这里都是直接与服务器交互。按订阅拉取帖子也在这里。</p>
 */
@Validated
@RestController
@RequestMapping("api/broadcast")
@RequiredArgsConstructor
public class BroadcastController {

    /**
     * 广播业务对象。
     */
    private final BroadcastService service;

    /**
     * 查询某个用户的资料。
     *
     * @param uid 用户公钥
     * @return 用户资料及消息信息（作者看 {@code from}），没有资料时 {@code data} 为 {@code null}
     */
    @GetMapping("userinfo/{uid}")
    public Result<BroadcastUserinfoRespVo> userinfo(@NotBlank @PathVariable String uid) {
        return Result.ok(service.userinfo(uid));
    }

    /**
     * 发布当前用户的资料（签名后作为广播消息发到服务端）。
     *
     * <p>作者固定是当前登录用户，正文里不带公钥。</p>
     *
     * @param userinfo 用户资料
     * @return 空结果
     */
    @PostMapping("userinfo")
    public Result<Void> userinfo(@Valid @RequestBody BroadcastUserinfo userinfo) {
        service.userinfo(userinfo);
        return Result.ok();
    }

    /**
     * 发布广播消息：{@code to} 传空字符串是发帖，填帖子消息 ID 是在该帖子下评论。一级帖子的
     * {@code replyToId} 表示被转发的一级帖子；评论的 {@code replyToId} 表示被回复的评论。
     *
     * @param req 发布目标与广播正文
     * @return 空结果
     */
    @PostMapping("message")
    public Result<Void> message(@Valid @RequestBody BroadcastMessageReq req) {
        service.message(req.message(), req.to());
        return Result.ok();
    }

    /**
     * 按消息 ID 查询一条广播消息（帖子或评论）。
     *
     * @param id 消息 ID
     * @return 广播消息，消息不存在时 {@code data} 为 {@code null}
     */
    @GetMapping("message/{id}")
    public Result<BroadcastMessageRespVo> message(@PathVariable @NotBlank String id) {
        return Result.ok(service.message(id));
    }

    /**
     * 分页查询广播消息列表：{@code toList} 传 {@code *} 拿帖子列表，传帖子消息 ID 拿该帖子的评论；
     * {@code fromList} 传作者公钥列表则只看这些人的内容（空列表表示不限作者）。
     *
     * <p>请求体直接复用 {@link MessageListReqVo}：{@code fromList} 传作者公钥列表、{@code toList} 传
     * {@code *}（帖子）或帖子 ID（评论），翻页用 {@code cursor} + {@code order}；{@code channel} 可以
     * 不传，传了则必须是 {@code BROADCAST_MESSAGE_NONE}，否则拒绝。</p>
     *
     * @param req 查询条件（作者、目标、游标、排序、分页）
     * @return 广播消息分页结果
     */
    @PostMapping("message/list")
    public Result<PageData<BroadcastMessageRespVo>> listMessage(@Valid @RequestBody MessageListReqVo req) {
        return Result.ok(service.listMessage(req));
    }

    /**
     * 拉取订阅流：当前用户订阅的这些作者的帖子，按消息 ID 倒序分页。
     *
     * @param pageSize 每页条数
     * @param cursor   翻页游标，仅返回 ID 小于该值的消息，为空表示第一页
     * @return 广播帖子分页结果
     */
    @PostMapping("message/listSubscribe")
    public Result<PageData<BroadcastMessageRespVo>> listSubscribeMessage(
            @NotNull Integer pageSize,
            String cursor
    ) {
        return Result.ok(service.listSubscribeMessage(pageSize, cursor));
    }

}
